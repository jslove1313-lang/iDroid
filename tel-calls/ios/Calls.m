// SPDX-License-Identifier: GPL-3.0-or-later
// Shows the Android phone's calls on iOS's own call screen (CallKit), and so in the Phone app's
// Recents. Calls dialed from iOS are shown as incoming ones: CallKit lets an app in the
// background report an incoming call, but refuses to start an outgoing one (error 6).
#import <AVFoundation/AVFoundation.h>
#import <CallKit/CallKit.h>
#import "App.h"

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

@interface Calls () <CXProviderDelegate>
@end

@implementation Calls {
  Link* _link;
  CXProvider* _provider;
  CXCallController* _controller;
  AVAudioPlayer* _silence;
  NSUUID* _call;  // the main queue's, as is _answered
  BOOL _answered;
  BOOL _dialed;   // this call was dialed from iOS
}

- (instancetype)initWithLink:(Link*)link {
  if ((self = [super init])) {
    _link = link;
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

- (void)say:(NSString*)text {
  if (self.note) self.note(text);
}

- (void)handle:(NSArray<NSString*>*)parts {
  NSString* verb = parts.firstObject;
  NSUUID* uuid = parts.count > 1 ? [[NSUUID alloc] initWithUUIDString:parts[1]] : nil;

  if ([verb isEqualToString:@"RING"] && uuid && parts.count > 2) {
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
                                      [self say:@"마지막 통화: 통화 화면을 띄웠어요."];
                                    } else if (retries > 0) {
                                      dispatch_after(dispatch_time(DISPATCH_TIME_NOW, NSEC_PER_SEC),
                                                     dispatch_get_main_queue(), ^{
                                                       [self present:uuid update:update retries:retries - 1];
                                                     });
                                    } else {
                                      [self say:[@"통화 화면 오류: " stringByAppendingString:error.description]];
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
  [_link send:[@"ANSWER " stringByAppendingString:action.callUUID.UUIDString.lowercaseString]];
  [action fulfill];
}

- (void)provider:(CXProvider*)provider performEndCallAction:(CXEndCallAction*)action {
  [_link send:[@"HANGUP " stringByAppendingString:action.callUUID.UUIDString.lowercaseString]];
  _call = nil;
  [action fulfill];
  [self keepAlive];
}

- (void)provider:(CXProvider*)provider didDeactivateAudioSession:(AVAudioSession*)audioSession {
  [self keepAlive];
}
@end
