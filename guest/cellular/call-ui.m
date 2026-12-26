// SPDX-License-Identifier: GPL-3.0-or-later

// CallKit is the public iOS system-call UI API. This provider is not CommCenter
// and does not register a cellular SIM or replace the built-in Phone application's
// dialing backend. Telecom on Android remains the owner of every real call.
#ifdef IDROID_LINUX_GUEST_BUILD
#import "linux/ios-api.h"
#else
#import <Foundation/Foundation.h>
#import <CallKit/CallKit.h>
#include <errno.h>
#include <string.h>
#include <stdlib.h>
#include <sys/sysctl.h>
#include <dispatch/dispatch.h>
#endif

enum { Ringing = 1, Active = 3, Presented = 1, Answer = 2, End = 3 };
struct HostCall { uint32_t id, state; char number[20]; };
struct Snapshot {
  uint32_t generation, offered;
  struct HostCall calls[4];
};
struct Control { uint32_t id, action, reserved[2]; };
_Static_assert(sizeof(struct Snapshot) == 120, "kernel/cellular.h snapshot");
_Static_assert(sizeof(struct Control) == 16, "kernel/cellular.h control");

static BOOL control(uint32_t id, uint32_t action) {
  struct Control c = {id, action, {0, 0}};
  return sysctlbyname("net.idroid.call.control", NULL, NULL, &c, sizeof c) == 0;
}

@interface HostCallEntry : NSObject
@property(nonatomic) uint32_t hostID;
@property(nonatomic, strong) NSUUID* uuid;
@property(nonatomic) uint32_t state;
@property(nonatomic) BOOL presented;
@property(nonatomic, strong) CXAction* pending;
@end
@implementation HostCallEntry
@end

@interface HostCallUI : NSObject <CXProviderDelegate>
@property(nonatomic, strong) CXProvider* provider;
@property(nonatomic, strong) NSMutableDictionary<NSNumber*, HostCallEntry*>* entries;
- (void)apply:(struct Snapshot)snapshot;
@end

@implementation HostCallUI
- (instancetype)init {
  self = [super init];
  if (!self) return nil;
  _entries = [NSMutableDictionary new];
  CXProviderConfiguration* cfg = [[CXProviderConfiguration alloc] initWithLocalizedName:@"iDroid"];
  cfg.supportsVideo = NO;
  cfg.maximumCallGroups = 4;
  cfg.maximumCallsPerCallGroup = 1;
  cfg.supportedHandleTypes = [NSSet setWithArray:@[@(CXHandleTypePhoneNumber), @(CXHandleTypeGeneric)]];
  _provider = [[CXProvider alloc] initWithConfiguration:cfg];
  [_provider setDelegate:self queue:dispatch_get_main_queue()];
  return self;
}

- (HostCallEntry*)entryForUUID:(NSUUID*)uuid {
  for (HostCallEntry* entry in self.entries.allValues)
    if ([entry.uuid isEqual:uuid]) return entry;
  return nil;
}

- (void)apply:(struct Snapshot)snapshot {
  NSMutableSet<NSNumber*>* seen = [NSMutableSet new];
  if (snapshot.offered) for (unsigned i = 0; i < 4; ++i) {
    struct HostCall call = snapshot.calls[i];
    if (!call.id) continue;
    NSNumber* key = @(call.id);
    [seen addObject:key];
    HostCallEntry* entry = self.entries[key];
    // A call not seen ringing here is not an incoming call owned by this provider.
    // In particular never invent a call if a native Phone dial attempt failed.
    if (!entry && call.state != Ringing) continue;
    if (!entry) {
      entry = [HostCallEntry new];
      entry.hostID = call.id;
      entry.uuid = [NSUUID UUID];
      entry.state = call.state;
      self.entries[key] = entry;
      CXCallUpdate* update = [CXCallUpdate new];
      size_t len = strnlen(call.number, sizeof call.number);
      NSString* handle = len ? [[NSString alloc] initWithBytes:call.number length:len encoding:NSASCIIStringEncoding] : nil;
      update.remoteHandle = [[CXHandle alloc] initWithType:handle.length ? CXHandleTypePhoneNumber : CXHandleTypeGeneric
                                                   value:handle.length ? handle : @"Unknown caller"];
      update.supportsHolding = NO;
      update.supportsGrouping = NO;
      update.supportsUngrouping = NO;
      update.supportsDTMF = NO;
      [self.provider reportNewIncomingCallWithUUID:entry.uuid update:update completion:^(NSError* error) {
        dispatch_async(dispatch_get_main_queue(), ^{
          if (self.entries[key] != entry) {
            if (!error) [self.provider reportCallWithUUID:entry.uuid endedAtDate:nil reason:CXCallEndedReasonRemoteEnded];
            return;
          }
          if (error) {
            // Rejection leaves Android's real phone controls available.
            NSLog(@"idroid-callui: CallKit incoming report failed domain=%@ code=%ld", error.domain, (long)error.code);
            return;
          }
          entry.presented = YES;
          control(entry.hostID, Presented);
        });
      }];
    }
    entry.state = call.state;
    if ([entry.pending isKindOfClass:[CXAnswerCallAction class]] && call.state == Active) {
      [entry.pending fulfill];
      entry.pending = nil;
    }
    if (entry.presented) control(entry.hostID, Presented); // lease, not an answer
  }
  for (NSNumber* key in [self.entries.allKeys copy]) {
    if ([seen containsObject:key]) continue;
    HostCallEntry* entry = self.entries[key];
    if (entry.pending) {
      if (snapshot.offered && [entry.pending isKindOfClass:[CXEndCallAction class]])
        [entry.pending fulfill];
      else [entry.pending fail];
      entry.pending = nil;
    }
    if (entry.presented)
      [self.provider reportCallWithUUID:entry.uuid endedAtDate:nil
                                 reason:snapshot.offered ? CXCallEndedReasonRemoteEnded : CXCallEndedReasonFailed];
    [self.entries removeObjectForKey:key];
  }
}

- (void)providerDidReset:(CXProvider*)provider {
  (void)provider;
  for (HostCallEntry* entry in self.entries.allValues)
    if (entry.pending) [entry.pending fail];
  [self.entries removeAllObjects];
}

- (void)provider:(CXProvider*)provider performAnswerCallAction:(CXAnswerCallAction*)action {
  (void)provider;
  HostCallEntry* entry = [self entryForUUID:action.callUUID];
  if (!entry.presented || entry.pending || entry.state != Ringing || !control(entry.hostID, Answer)) {
    [action fail];
    return;
  }
  // Fulfill only when Android actually reports an active call.
  entry.pending = action;
}

- (void)provider:(CXProvider*)provider performEndCallAction:(CXEndCallAction*)action {
  (void)provider;
  HostCallEntry* entry = [self entryForUUID:action.callUUID];
  if (!entry.presented || entry.pending || !control(entry.hostID, End)) {
    [action fail];
    return;
  }
  entry.pending = action;
}

- (void)provider:(CXProvider*)provider timedOutPerformingAction:(CXAction*)action {
  (void)provider;
  for (HostCallEntry* entry in self.entries.allValues)
    if (entry.pending == action) entry.pending = nil;
}
@end

int main(void) {
  // An unavailable framework/provider cannot be allowed to stop SIM publication.
  HostCallUI* ui = nil;
  @try { @autoreleasepool { ui = [HostCallUI new]; } }
  @catch (NSException* exception) {
    NSLog(@"idroid-callui: CallKit provider unavailable (%@)", exception.name);
    return 0;
  }
  if (!ui.provider) return 0;
  dispatch_async(dispatch_get_global_queue(QOS_CLASS_UTILITY, 0), ^{
    struct Snapshot snapshot = {0};
    uint32_t seen = 0;
    for (;;) @autoreleasepool {
      struct Snapshot next = {0};
      size_t size = sizeof next;
      if (sysctlbyname("net.idroid.calls", &next, &size, &seen, sizeof seen) == 0) {
        if (size != sizeof next) break;
        snapshot = next;
        seen = next.generation;
      } else if (errno != EAGAIN && errno != EINTR) {
        NSLog(@"idroid-callui: calls ABI unavailable: %s", strerror(errno));
        break;
      }
      const struct Snapshot current = snapshot;
      dispatch_async(dispatch_get_main_queue(), ^{ [ui apply:current]; });
    }
    dispatch_async(dispatch_get_main_queue(), ^{ [ui apply:(struct Snapshot){0}]; exit(0); });
  });
  dispatch_main();
}
