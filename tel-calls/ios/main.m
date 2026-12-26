// SPDX-License-Identifier: GPL-3.0-or-later
// Shows the Android phone's calls on iOS's own call screen (CallKit), and so in the Phone app's
// Recents. Calls dialed from iOS are shown as incoming ones: CallKit lets an app in the
// background report an incoming call, but refuses to start an outgoing one (error 6).
// The bridge app on Android (CallServer.java) says what the phone is doing over loopback.
#import <AVFoundation/AVFoundation.h>
#import <CallKit/CallKit.h>
#import <UIKit/UIKit.h>
#include <arpa/inet.h>
#include <netinet/in.h>
#include <string.h>
#include <sys/socket.h>
#include <unistd.h>

static const uint16_t kPort = 8767;

// One second of silence as a WAV file. Playing it in a loop keeps iOS from suspending the app.
static NSData* silentWav(void) {
  const uint32_t rate = 8000, bytes = rate * 2;
  struct __attribute__((packed)) {
    char riff[4];
    uint32_t size;
    char wave[4], fmt[4];
    uint32_t fmtSize;
    uint16_t format, channels;
    uint32_t sampleRate, byteRate;
    uint16_t align, bits;
    char data[4];
    uint32_t dataSize;
  } h = {{'R', 'I', 'F', 'F'}, 36 + bytes, {'W', 'A', 'V', 'E'}, {'f', 'm', 't', ' '}, 16,
         1, 1, rate, bytes, 2, 16, {'d', 'a', 't', 'a'}, bytes};
  NSMutableData* wav = [NSMutableData dataWithBytes:&h length:sizeof h];
  [wav increaseLengthBy:bytes];
  return wav;
}

@interface Calls : NSObject <CXProviderDelegate>
@property(nonatomic, copy) void (^status)(NSString* text);
- (void)start;
@end

@implementation Calls {
  CXProvider* _provider;
  CXCallController* _controller;
  AVAudioPlayer* _silence;
  NSUUID* _call;  // the main queue's, as is _answered
  BOOL _answered;
  BOOL _dialed;   // this call was dialed from iOS
  NSString* _state;  // the connection, and what became of the last call
  NSString* _event;
  int _fd;        // guarded by @synchronized(self)
}

- (instancetype)init {
  if ((self = [super init])) {
    _fd = -1;
    CXProviderConfiguration* config = [[CXProviderConfiguration alloc] init];
    config.supportsVideo = NO;
    // The Android phone does the ringing.
    config.ringtoneSound = @"silent.wav";
    config.maximumCallGroups = 1;
    config.maximumCallsPerCallGroup = 1;
    config.supportedHandleTypes = [NSSet setWithObject:@(CXHandleTypePhoneNumber)];
    _provider = [[CXProvider alloc] initWithConfiguration:config];
    [_provider setDelegate:self queue:nil];
    _controller = [[CXCallController alloc] init];
  }
  return self;
}

- (void)start {
  [self keepAlive];
  [NSNotificationCenter.defaultCenter addObserver:self
                                         selector:@selector(keepAlive)
                                             name:AVAudioSessionInterruptionNotification
                                           object:nil];
  [NSThread detachNewThreadSelector:@selector(run) toTarget:self withObject:nil];
}

- (void)keepAlive {
  AVAudioSession* session = AVAudioSession.sharedInstance;
  [session setCategory:AVAudioSessionCategoryPlayback
           withOptions:AVAudioSessionCategoryOptionMixWithOthers
                 error:nil];
  [session setActive:YES error:nil];
  if (!_silence) {
    _silence = [[AVAudioPlayer alloc] initWithData:silentWav() error:nil];
    _silence.numberOfLoops = -1;
  }
  [_silence play];
}

- (void)refresh {
  if (!self.status || !_state) return;
  self.status(_event ? [[_state stringByAppendingString:@"\n\n"] stringByAppendingString:_event] : _state);
}

- (void)report:(NSString*)state {
  _state = state;
  [self refresh];
}

- (void)note:(NSString*)event {
  _event = event;
  [self refresh];
}

// Until the bridge has given this app a key, or after it stops taking it.
- (void)showWaiting {
  BOOL paired = [NSUserDefaults.standardUserDefaults stringForKey:@"key"] != nil;
  [self report:paired ? @"갤럭시 브리지를 기다리는 중…"
                      : @"갤럭시에서 'iOS 전화 브리지' 앱을 열고\n'iOS 앱 연결' 버튼을 누르세요."];
}

- (void)send:(NSString*)line {
  @synchronized(self) {
    if (_fd < 0) return;
    NSString* full = [line stringByAppendingString:@"\n"];
    const char* bytes = full.UTF8String;
    send(_fd, bytes, strlen(bytes), 0);
  }
}

// Connects, reads lines, and connects again for as long as the app runs.
- (void)run {
  for (;;) {
    @autoreleasepool {
      int fd = socket(AF_INET, SOCK_STREAM, 0);
      struct sockaddr_in to = {0};
      to.sin_len = sizeof to;
      to.sin_family = AF_INET;
      to.sin_port = htons(kPort);
      to.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
      if (fd >= 0 && connect(fd, (struct sockaddr*)&to, sizeof to) == 0) {
        int one = 1;
        setsockopt(fd, SOL_SOCKET, SO_NOSIGPIPE, &one, sizeof one);
        @synchronized(self) {
          _fd = fd;
        }
        NSString* key = [NSUserDefaults.standardUserDefaults stringForKey:@"key"];
        [self send:key ? [@"HELLO " stringByAppendingString:key] : @"PAIR"];
        [self read:fd];
        @synchronized(self) {
          _fd = -1;
        }
      }
      if (fd >= 0) close(fd);
      // After the lines just read have been handled, which may have changed the key.
      dispatch_async(dispatch_get_main_queue(), ^{
        [self showWaiting];
      });
    }
    sleep(2);
  }
}

- (void)read:(int)fd {
  NSMutableData* pending = [NSMutableData data];
  char buffer[256];
  ssize_t n;
  while ((n = recv(fd, buffer, sizeof buffer, 0)) > 0) {
    [pending appendBytes:buffer length:(NSUInteger)n];
    const char* newline;
    while ((newline = memchr(pending.bytes, '\n', pending.length))) {
      NSUInteger length = (NSUInteger)(newline - (const char*)pending.bytes);
      NSString* line = [[NSString alloc] initWithBytes:pending.bytes length:length encoding:NSUTF8StringEncoding];
      [pending replaceBytesInRange:NSMakeRange(0, length + 1) withBytes:NULL length:0];
      if (line) {
        dispatch_async(dispatch_get_main_queue(), ^{
          [self handle:line];
        });
      }
    }
    if (pending.length > 1024) break;
  }
}

- (void)handle:(NSString*)line {
  NSArray<NSString*>* parts = [line componentsSeparatedByString:@" "];
  NSString* verb = parts.firstObject;
  NSUUID* uuid = parts.count > 1 ? [[NSUUID alloc] initWithUUIDString:parts[1]] : nil;

  if ([verb isEqualToString:@"KEY"] && parts.count > 1) {
    [NSUserDefaults.standardUserDefaults setObject:parts[1] forKey:@"key"];
  } else if ([verb isEqualToString:@"DENIED"]) {
    [NSUserDefaults.standardUserDefaults removeObjectForKey:@"key"];
  } else if ([verb isEqualToString:@"RING"] && uuid && parts.count > 2) {
    [self show:uuid number:parts[2] dialed:NO];
  } else if ([verb isEqualToString:@"OUT"] && uuid && parts.count > 2) {
    [self show:uuid number:parts[2] dialed:YES];
  } else if ([verb isEqualToString:@"ACTIVE"] && [uuid isEqual:_call] && !_answered) {
    // Answered on the Android side. In the background iOS will not let us answer here too:
    // then take the call screen down.
    CXAnswerCallAction* answer = [[CXAnswerCallAction alloc] initWithCallUUID:uuid];
    [_controller requestTransaction:[[CXTransaction alloc] initWithAction:answer]
                         completion:^(NSError* error) {
                           if (!error) return;
                           dispatch_async(dispatch_get_main_queue(), ^{
                             [self->_provider reportCallWithUUID:uuid
                                                     endedAtDate:nil
                                                          reason:CXCallEndedReasonAnsweredElsewhere];
                           });
                         }];
  } else if ([verb isEqualToString:@"END"] && [uuid isEqual:_call]) {
    [self endCurrent];
  } else if ([verb isEqualToString:@"IDLE"]) {
    // What the bridge says first when no call is going on.
    [self report:@"갤럭시에 연결됨\n\n앱을 위로 밀어 닫지 말고 홈 화면으로 나가세요."];
    [self endCurrent];
  }
}

- (void)show:(NSUUID*)uuid number:(NSString*)number dialed:(BOOL)dialed {
  CXCallUpdate* update = [[CXCallUpdate alloc] init];
  if ([number isEqualToString:@"-"]) {
    update.localizedCallerName = @"번호 없음";
  } else {
    update.remoteHandle = [[CXHandle alloc] initWithType:CXHandleTypePhoneNumber value:number];
    if (dialed) update.localizedCallerName = [@"거는 중 " stringByAppendingString:number];
  }
  update.hasVideo = NO;
  update.supportsHolding = NO;
  update.supportsDTMF = NO;
  update.supportsGrouping = NO;
  update.supportsUngrouping = NO;
  if ([uuid isEqual:_call]) {
    [_provider reportCallWithUUID:uuid updated:update];
    return;
  }
  [self endCurrent];
  _call = uuid;
  _answered = NO;
  _dialed = dialed;
  // iOS may still be busy giving up on its own cellular attempt: try again for a while.
  [self present:uuid update:update retries:5];
}

- (void)present:(NSUUID*)uuid update:(CXCallUpdate*)update retries:(int)retries {
  if (![uuid isEqual:_call]) return;  // already over
  [_provider reportNewIncomingCallWithUUID:uuid
                                    update:update
                                completion:^(NSError* error) {
                                  dispatch_async(dispatch_get_main_queue(), ^{
                                    if (!error) {
                                      [self note:@"마지막 통화: 통화 화면을 띄웠어요."];
                                    } else if (retries > 0) {
                                      dispatch_after(dispatch_time(DISPATCH_TIME_NOW, NSEC_PER_SEC),
                                                     dispatch_get_main_queue(), ^{
                                                       [self present:uuid update:update retries:retries - 1];
                                                     });
                                    } else {
                                      [self note:[@"통화 화면 오류: " stringByAppendingString:error.description]];
                                      [self forget:uuid];
                                    }
                                  });
                                }];
}

- (void)forget:(NSUUID*)uuid {
  if ([uuid isEqual:_call]) _call = nil;
}

- (void)endCurrent {
  if (!_call) return;
  // A dialed call that was never picked up on this screen is not a missed call.
  [_provider reportCallWithUUID:_call
                    endedAtDate:nil
                         reason:_dialed && !_answered ? CXCallEndedReasonAnsweredElsewhere
                                                      : CXCallEndedReasonRemoteEnded];
  _call = nil;
  [self keepAlive];
}

- (void)providerDidReset:(CXProvider*)provider {
  _call = nil;
}

- (void)provider:(CXProvider*)provider performAnswerCallAction:(CXAnswerCallAction*)action {
  _answered = YES;
  [self send:[@"ANSWER " stringByAppendingString:action.callUUID.UUIDString.lowercaseString]];
  [action fulfill];
}

- (void)provider:(CXProvider*)provider performEndCallAction:(CXEndCallAction*)action {
  [self send:[@"HANGUP " stringByAppendingString:action.callUUID.UUIDString.lowercaseString]];
  _call = nil;
  [action fulfill];
  [self keepAlive];
}

- (void)provider:(CXProvider*)provider didDeactivateAudioSession:(AVAudioSession*)audioSession {
  [self keepAlive];
}
@end

@interface AppDelegate : UIResponder <UIApplicationDelegate>
@property(nonatomic) Calls* calls;
@property(nonatomic, weak) UILabel* label;
@property(nonatomic, copy) NSString* text;
@end

@implementation AppDelegate
- (BOOL)application:(UIApplication*)application didFinishLaunchingWithOptions:(NSDictionary*)options {
  self.text = @"갤럭시 브리지에 연결하는 중…";
  self.calls = [[Calls alloc] init];
  __weak AppDelegate* weak = self;
  self.calls.status = ^(NSString* text) {
    weak.text = text;
    weak.label.text = text;
  };
  [self.calls start];
  return YES;
}
@end

@interface SceneDelegate : UIResponder <UIWindowSceneDelegate>
@property(nonatomic) UIWindow* window;
@end

@implementation SceneDelegate
- (void)scene:(UIScene*)scene willConnectToSession:(UISceneSession*)session options:(UISceneConnectionOptions*)options {
  if (![scene isKindOfClass:UIWindowScene.class]) return;
  AppDelegate* app = (AppDelegate*)UIApplication.sharedApplication.delegate;
  UIViewController* root = [[UIViewController alloc] init];
  root.view.backgroundColor = UIColor.systemBackgroundColor;
  UILabel* label = [[UILabel alloc] init];
  label.numberOfLines = 0;
  label.textAlignment = NSTextAlignmentCenter;
  label.text = app.text;
  label.translatesAutoresizingMaskIntoConstraints = NO;
  [root.view addSubview:label];
  [NSLayoutConstraint activateConstraints:@[
    [label.centerYAnchor constraintEqualToAnchor:root.view.centerYAnchor],
    [label.leadingAnchor constraintEqualToAnchor:root.view.leadingAnchor constant:32],
    [label.trailingAnchor constraintEqualToAnchor:root.view.trailingAnchor constant:-32],
  ]];
  app.label = label;
  self.window = [[UIWindow alloc] initWithWindowScene:(UIWindowScene*)scene];
  self.window.rootViewController = root;
  [self.window makeKeyAndVisible];
}
@end

int main(int argc, char* argv[]) {
  @autoreleasepool {
    return UIApplicationMain(argc, argv, nil, NSStringFromClass(AppDelegate.class));
  }
}
