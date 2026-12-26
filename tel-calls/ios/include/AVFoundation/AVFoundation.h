#import <Foundation/Foundation.h>
extern NSString* const AVAudioSessionCategoryPlayback;
extern NSString* const AVAudioSessionInterruptionNotification;
#define AVAudioSessionCategoryOptionMixWithOthers ((NSUInteger)1)
@interface AVAudioSession : NSObject
@property(class, readonly, strong) AVAudioSession* sharedInstance;
- (BOOL)setCategory:(NSString*)c withOptions:(NSUInteger)o error:(id*)e;
- (BOOL)setActive:(BOOL)a error:(id*)e;
@end
@interface AVAudioPlayer : NSObject
- (instancetype)initWithData:(NSData*)d error:(id*)e;
@property NSInteger numberOfLoops;
- (BOOL)play;
@end
