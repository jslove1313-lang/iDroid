// Only the declarations main.m uses, written by hand: there is no Apple SDK here.
#pragma once
#include <stdint.h>
#include <stddef.h>
typedef _Bool BOOL;
#define YES __objc_yes
#define NO __objc_no
#define nil ((void*)0)
typedef unsigned long NSUInteger;
typedef long NSInteger;
typedef double CGFloat;
#define INNER __attribute__((objc_returns_inner_pointer))
@class NSString, NSArray<T>;
@protocol NSObject
@end
__attribute__((objc_root_class))
@interface NSObject <NSObject> {
  Class isa;
}
+ (instancetype)alloc;
+ (Class)class;
- (instancetype)init;
- (BOOL)isEqual:(id)o;
- (BOOL)isKindOfClass:(Class)c;
@end
@interface NSString : NSObject
- (instancetype)initWithBytes:(const void*)b length:(NSUInteger)n encoding:(NSUInteger)e;
@property(readonly) const char* UTF8String INNER;
@property(readonly, copy) NSString* lowercaseString;
- (NSString*)stringByAppendingString:(NSString*)s;
- (BOOL)isEqualToString:(NSString*)s;
- (NSArray<NSString*>*)componentsSeparatedByString:(NSString*)s;
@end
#define NSUTF8StringEncoding ((NSUInteger)4)
NSString* NSStringFromClass(Class c);
void NSLog(NSString* f, ...);
@interface NSArray<T> : NSObject
+ (instancetype)arrayWithObjects:(const id __unsafe_unretained[])o count:(NSUInteger)n;
@property(readonly) NSUInteger count;
@property(readonly) T firstObject;
- (T)objectAtIndexedSubscript:(NSUInteger)i;
@end
@interface NSSet : NSObject
+ (instancetype)setWithObject:(id)o;
@end
@interface NSNumber : NSObject
+ (NSNumber*)numberWithInt:(int)v;
+ (NSNumber*)numberWithLong:(long)v;
+ (NSNumber*)numberWithInteger:(NSInteger)v;
@end
@interface NSDictionary : NSObject
@end
@interface NSData : NSObject
+ (instancetype)dataWithBytes:(const void*)b length:(NSUInteger)n;
+ (instancetype)data;
@property(readonly) const void* bytes INNER;
@property(readonly) NSUInteger length;
@end
typedef struct _NSRange { NSUInteger location, length; } NSRange;
static inline NSRange NSMakeRange(NSUInteger a, NSUInteger b) { NSRange r = {a, b}; return r; }
@interface NSMutableData : NSData
- (void)increaseLengthBy:(NSUInteger)n;
- (void)appendBytes:(const void*)b length:(NSUInteger)n;
- (void)replaceBytesInRange:(NSRange)r withBytes:(const void*)b length:(NSUInteger)n;
@end
@interface NSUUID : NSObject
- (instancetype)initWithUUIDString:(NSString*)s;
@property(readonly, copy) NSString* UUIDString;
@end
@interface NSError : NSObject
@property(readonly, copy) NSString* description;
@end
@interface NSNotificationCenter : NSObject
@property(class, readonly, strong) NSNotificationCenter* defaultCenter;
- (void)addObserver:(id)o selector:(SEL)s name:(NSString*)n object:(id)obj;
@end
@interface NSThread : NSObject
+ (void)detachNewThreadSelector:(SEL)s toTarget:(id)t withObject:(id)o;
@end
@interface NSUserDefaults : NSObject
@property(class, readonly, strong) NSUserDefaults* standardUserDefaults;
- (NSString*)stringForKey:(NSString*)k;
- (void)setObject:(id)o forKey:(NSString*)k;
- (void)removeObjectForKey:(NSString*)k;
@end
// libdispatch: the main queue is a global object, not a function.
typedef struct dispatch_queue_s* dispatch_queue_t;
extern struct dispatch_queue_s _dispatch_main_q;
#define dispatch_get_main_queue() (&_dispatch_main_q)
void dispatch_async(dispatch_queue_t q, void (^b)(void));
typedef uint64_t dispatch_time_t;
#define DISPATCH_TIME_NOW 0ull
#define NSEC_PER_SEC 1000000000ull
dispatch_time_t dispatch_time(dispatch_time_t when, int64_t delta);
void dispatch_after(dispatch_time_t when, dispatch_queue_t q, void (^b)(void));
