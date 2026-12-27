// SPDX-License-Identifier: GPL-3.0-or-later
// The line protocol of android/CallServer.java, from the app's end.
#import "App.h"
#import <CommonCrypto/CommonHMAC.h>
#include <arpa/inet.h>
#include <netinet/in.h>
#include <sys/socket.h>
#include <unistd.h>

static const uint16_t kPort = 8767;

static NSString* Hex(const unsigned char* bytes, size_t length) {
  NSMutableString* hex = [NSMutableString stringWithCapacity:length * 2];
  for (size_t i = 0; i < length; i++) [hex appendFormat:@"%02x", bytes[i]];
  return hex;
}

static NSString* Hmac(NSString* key, NSString* text) {
  unsigned char mac[CC_SHA256_DIGEST_LENGTH];
  NSData* k = [key dataUsingEncoding:NSUTF8StringEncoding];
  NSData* t = [text dataUsingEncoding:NSUTF8StringEncoding];
  CCHmac(kCCHmacAlgSHA256, k.bytes, k.length, t.bytes, t.length, mac);
  return Hex(mac, sizeof mac);
}

NSString* Packed(NSString* s) {
  return s.length ? [[s dataUsingEncoding:NSUTF8StringEncoding] base64EncodedStringWithOptions:0] : @"-";
}

NSString* Unpacked(NSString* s) {
  if ([s isEqualToString:@"-"]) return @"";
  NSData* data = [[NSData alloc] initWithBase64EncodedString:s options:0];
  return data ? [[NSString alloc] initWithData:data encoding:NSUTF8StringEncoding] ?: @"" : @"";
}

@implementation Link {
  int _fd;              // guarded by @synchronized(self), as is _code
  NSString* _code;      // a pairing code waiting to be used
  dispatch_semaphore_t _wake;
  NSMutableData* _pending;  // the reading thread's, as is _problem
  NSString* _problem;       // why the last pairing or login did not work
}

- (instancetype)init {
  if ((self = [super init])) {
    _fd = -1;
    _wake = dispatch_semaphore_create(0);
  }
  return self;
}

- (void)start {
  [NSThread detachNewThreadSelector:@selector(run) toTarget:self withObject:nil];
}

- (BOOL)connected {
  @synchronized(self) {
    return _fd >= 0;
  }
}

static void Write(int fd, NSString* line) {
  NSData* data = [[line stringByAppendingString:@"\n"] dataUsingEncoding:NSUTF8StringEncoding];
  const char* bytes = data.bytes;
  size_t left = data.length;
  while (left > 0) {
    ssize_t n = send(fd, bytes, left, 0);
    if (n <= 0) return;
    bytes += n;
    left -= (size_t)n;
  }
}

- (void)send:(NSString*)line {
  @synchronized(self) {
    if (_fd >= 0) Write(_fd, line);
  }
}

- (void)pairWithCode:(NSString*)code {
  @synchronized(self) {
    _code = [code copy];
    if (_fd >= 0) shutdown(_fd, SHUT_RDWR);
  }
  dispatch_semaphore_signal(_wake);
}

- (NSString*)readLine:(int)fd {
  for (;;) {
    const char* newline = _pending.length ? memchr(_pending.bytes, '\n', _pending.length) : NULL;
    if (newline) {
      NSUInteger length = (NSUInteger)(newline - (const char*)_pending.bytes);
      NSString* line = [[NSString alloc] initWithBytes:_pending.bytes length:length encoding:NSUTF8StringEncoding];
      [_pending replaceBytesInRange:NSMakeRange(0, length + 1) withBytes:NULL length:0];
      return line ?: @"";
    }
    if (_pending.length > 1 << 20) return nil;
    char buffer[4096];
    ssize_t n = recv(fd, buffer, sizeof buffer, 0);
    if (n <= 0) return nil;
    [_pending appendBytes:buffer length:(NSUInteger)n];
  }
}

- (void)report:(BOOL)connected message:(NSString*)message {
  dispatch_async(dispatch_get_main_queue(), ^{
    [self.delegate linkConnected:connected message:message];
  });
}

static void SetTimeout(int fd, int seconds) {
  struct timeval wait = {seconds, 0};
  setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &wait, sizeof wait);
}

// Proves to the bridge that we hold the key, and has it prove the same.
- (BOOL)logIn:(int)fd key:(NSString*)key {
  unsigned char random[16];
  arc4random_buf(random, sizeof random);
  NSString* mine = Hex(random, sizeof random);
  Write(fd, [@"HELLO " stringByAppendingString:mine]);
  NSArray<NSString*>* reply = [[self readLine:fd] componentsSeparatedByString:@" "];
  if (reply.count != 3 || ![reply[0] isEqualToString:@"HELLO"]) return NO;
  NSString* theirs = reply[1];
  if (![reply[2] isEqualToString:Hmac(key, [NSString stringWithFormat:@"bridge %@ %@", mine, theirs])]) return NO;
  Write(fd, [@"AUTH " stringByAppendingString:Hmac(key, [NSString stringWithFormat:@"app %@ %@", theirs, mine])]);
  return [[self readLine:fd] isEqualToString:@"OK"];
}

// One connection: to use a pairing code, or to stay and pass lines on until it ends.
- (void)talk:(int)fd {
  _pending = [NSMutableData data];
  SetTimeout(fd, 5);
  NSString* code;
  @synchronized(self) {
    code = _code;
    _code = nil;
  }
  NSUserDefaults* defaults = NSUserDefaults.standardUserDefaults;
  if (code) {
    Write(fd, [@"PAIR " stringByAppendingString:code]);
    NSArray<NSString*>* reply = [[self readLine:fd] componentsSeparatedByString:@" "];
    if (reply.count == 2 && [reply[0] isEqualToString:@"KEY"]) {
      [defaults setObject:reply[1] forKey:@"key"];
      _problem = nil;
      dispatch_semaphore_signal(_wake);  // come back at once
    } else {
      _problem = @"번호가 틀렸거나 시간이 지났어요. 갤럭시에서 새 번호를 만들어 주세요.";
      [self report:NO message:_problem];
    }
    return;
  }
  NSString* key = [defaults stringForKey:@"key"];
  if (!key) {
    [self report:NO message:_problem ?: @"갤럭시의 'iOS 전화 브리지'에서 'iOS 앱 연결'을 누르고,\n나온 6자리 번호를 아래에 입력하세요."];
    return;
  }
  if (![self logIn:fd key:key]) {
    [self report:NO message:@"연결 정보가 맞지 않아요. 갤럭시에서 새 번호를 만들어 다시 연결해 주세요."];
    return;
  }
  _problem = nil;
  SetTimeout(fd, 60);  // the bridge says something every 20 seconds
  @synchronized(self) {
    if (_code) return;
    _fd = fd;
  }
  [self report:YES message:@"갤럭시에 연결됨. 앱을 닫지 말고 홈으로 나가세요."];
  NSString* line;
  while ((line = [self readLine:fd])) {
    NSString* text = line;
    dispatch_async(dispatch_get_main_queue(), ^{
      [self.delegate linkLine:text];
    });
  }
  @synchronized(self) {
    _fd = -1;
  }
  [self report:NO message:@"갤럭시 브리지를 기다리는 중…"];
}

// Connects, and connects again for as long as the app runs.
- (void)run {
  for (;;) {
    @autoreleasepool {
      int fd = socket(AF_INET, SOCK_STREAM, 0);
      struct sockaddr_in to = {0};
      to.sin_len = sizeof to;
      to.sin_family = AF_INET;
      to.sin_port = htons(kPort);
      to.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
      int one = 1;
      setsockopt(fd, SOL_SOCKET, SO_NOSIGPIPE, &one, sizeof one);
      if (fd >= 0 && connect(fd, (struct sockaddr*)&to, sizeof to) == 0) {
        [self talk:fd];
      } else {
        [self report:NO message:@"갤럭시 브리지를 기다리는 중…\n갤럭시에서 'iOS 전화 브리지' 앱을 한 번 열어 주세요."];
      }
      if (fd >= 0) close(fd);
    }
    dispatch_semaphore_wait(_wake, dispatch_time(DISPATCH_TIME_NOW, 2 * NSEC_PER_SEC));
  }
}
@end
