#import <Foundation/Foundation.h>
#import <AVFoundation/AVFoundation.h>
typedef enum CXHandleType : NSInteger { CXHandleTypeGeneric = 1, CXHandleTypePhoneNumber = 2 } CXHandleType;
typedef enum CXCallEndedReason : NSInteger { CXCallEndedReasonFailed = 1, CXCallEndedReasonRemoteEnded = 2 } CXCallEndedReason;
@interface CXHandle : NSObject
- (instancetype)initWithType:(CXHandleType)t value:(NSString*)v;
@end
@interface CXCallUpdate : NSObject
@property(copy) CXHandle* remoteHandle;
@property(copy) NSString* localizedCallerName;
@property BOOL hasVideo, supportsHolding, supportsDTMF, supportsGrouping, supportsUngrouping;
@end
@interface CXProviderConfiguration : NSObject
@property BOOL supportsVideo;
@property NSUInteger maximumCallGroups, maximumCallsPerCallGroup;
@property(copy) NSSet* supportedHandleTypes;
@end
@interface CXAction : NSObject
- (void)fulfill;
@end
@interface CXCallAction : CXAction
@property(readonly, copy) NSUUID* callUUID;
- (instancetype)initWithCallUUID:(NSUUID*)u;
@end
@interface CXAnswerCallAction : CXCallAction
@end
@interface CXEndCallAction : CXCallAction
@end
@interface CXStartCallAction : CXCallAction
- (instancetype)initWithCallUUID:(NSUUID*)u handle:(CXHandle*)h;
@end
@class CXProvider;
@protocol CXProviderDelegate <NSObject>
- (void)providerDidReset:(CXProvider*)p;
@optional
- (void)provider:(CXProvider*)p performStartCallAction:(CXStartCallAction*)a;
- (void)provider:(CXProvider*)p performAnswerCallAction:(CXAnswerCallAction*)a;
- (void)provider:(CXProvider*)p performEndCallAction:(CXEndCallAction*)a;
- (void)provider:(CXProvider*)p didDeactivateAudioSession:(AVAudioSession*)s;
@end
@interface CXProvider : NSObject
- (instancetype)initWithConfiguration:(CXProviderConfiguration*)c;
- (void)setDelegate:(id<CXProviderDelegate>)d queue:(dispatch_queue_t)q;
- (void)reportNewIncomingCallWithUUID:(NSUUID*)u update:(CXCallUpdate*)up completion:(void (^)(NSError*))c;
- (void)reportOutgoingCallWithUUID:(NSUUID*)u startedConnectingAtDate:(id)d;
- (void)reportOutgoingCallWithUUID:(NSUUID*)u connectedAtDate:(id)d;
- (void)reportCallWithUUID:(NSUUID*)u updated:(CXCallUpdate*)up;
- (void)reportCallWithUUID:(NSUUID*)u endedAtDate:(id)d reason:(CXCallEndedReason)r;
@end
@interface CXTransaction : NSObject
- (instancetype)initWithAction:(CXAction*)a;
@end
@interface CXCallController : NSObject
- (void)requestTransaction:(CXTransaction*)t completion:(void (^)(NSError*))c;
@end
