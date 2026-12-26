// SPDX-License-Identifier: GPL-3.0-or-later
//
// Minimal independently declared public Darwin/Objective-C interfaces used by
// call-ui.m when cross-compiling without Xcode. This is not an SDK: it contains
// no implementations, copied SDK headers, firmware, or Apple libraries.
// API reference: https://developer.apple.com/documentation/foundation
// https://developer.apple.com/documentation/callkit
// https://developer.apple.com/documentation/dispatch
// Darwin man pages for sysctlbyname and errno; Objective-C runtime ABI as
// implemented by LLVM Clang. The target is the ordinary iOS arm64 ABI.
#pragma once

typedef __UINT32_TYPE__ uint32_t;
typedef __SIZE_TYPE__ size_t;
typedef __UINTPTR_TYPE__ NSUInteger;
typedef __INTPTR_TYPE__ NSInteger;
typedef _Bool BOOL;

#define YES ((BOOL)1)
#define NO ((BOOL)0)
#define nil ((id)0)
#define NULL ((void*)0)

// Darwin values, intentionally not the host Linux errno values.
#define EINTR 4
#define EAGAIN 35
extern int* __error(void);
#define errno (*__error())
extern int sysctlbyname(const char*, void*, size_t*, void*, size_t);
extern size_t strnlen(const char*, size_t);
extern char* strerror(int);
extern void exit(int) __attribute__((noreturn));

typedef struct dispatch_queue_s* dispatch_queue_t;
typedef void (^dispatch_block_t)(void);
extern struct dispatch_queue_s _dispatch_main_q;
static inline dispatch_queue_t dispatch_get_main_queue(void) { return &_dispatch_main_q; }
extern dispatch_queue_t dispatch_get_global_queue(long, unsigned long);
extern void dispatch_async(dispatch_queue_t, dispatch_block_t);
extern void dispatch_main(void) __attribute__((noreturn));
#define QOS_CLASS_UTILITY 0x11

@class NSString, NSNumber, NSDate, NSUUID, NSError, NSException;
@class CXProvider, CXAction, CXAnswerCallAction, CXEndCallAction;
typedef struct {
  NSUInteger state;
  id __unsafe_unretained *itemsPtr;
  unsigned long *mutationsPtr;
  unsigned long extra[5];
} NSFastEnumerationState;
@protocol NSFastEnumeration
- (NSUInteger)countByEnumeratingWithState:(NSFastEnumerationState*)state
                                  objects:(id __unsafe_unretained[])buffer
                                    count:(NSUInteger)len;
@end

__attribute__((objc_root_class))
@interface NSObject
+ (instancetype)alloc;
+ (instancetype)new;
+ (Class)class;
- (instancetype)init;
- (BOOL)isEqual:(id)object;
- (BOOL)isKindOfClass:(Class)cls;
- (id)copy;
@end
@interface NSString : NSObject
@property(readonly) NSUInteger length;
- (instancetype)initWithBytes:(const void*)bytes length:(NSUInteger)length encoding:(NSUInteger)encoding;
@end
enum { NSASCIIStringEncoding = 1 };
@interface NSNumber : NSObject
+ (NSNumber*)numberWithInt:(int)value;
+ (NSNumber*)numberWithUnsignedInt:(unsigned int)value;
+ (NSNumber*)numberWithLong:(long)value;
+ (NSNumber*)numberWithUnsignedLong:(unsigned long)value;
+ (NSNumber*)numberWithInteger:(NSInteger)value;
+ (NSNumber*)numberWithUnsignedInteger:(NSUInteger)value;
@end
@interface NSArray<__covariant ObjectType> : NSObject <NSFastEnumeration>
+ (instancetype)arrayWithObjects:(const id [])objects count:(NSUInteger)count;
@end
@interface NSDictionary<__covariant KeyType, __covariant ObjectType> : NSObject <NSFastEnumeration>
@property(readonly) NSArray<KeyType>* allKeys;
@property(readonly) NSArray<ObjectType>* allValues;
- (ObjectType)objectForKeyedSubscript:(KeyType)key;
@end
@interface NSMutableDictionary<KeyType, ObjectType> : NSDictionary<KeyType, ObjectType>
- (void)setObject:(ObjectType)object forKeyedSubscript:(KeyType)key;
- (void)removeObjectForKey:(KeyType)key;
- (void)removeAllObjects;
@end
@interface NSSet<__covariant ObjectType> : NSObject <NSFastEnumeration>
+ (instancetype)setWithArray:(NSArray<ObjectType>*)array;
- (BOOL)containsObject:(ObjectType)object;
@end
@interface NSMutableSet<ObjectType> : NSSet<ObjectType>
- (void)addObject:(ObjectType)object;
@end
@interface NSUUID : NSObject
+ (instancetype)UUID;
@end
@interface NSError : NSObject
@property(readonly) NSString* domain;
@property(readonly) NSInteger code;
@end
@interface NSException : NSObject
@property(readonly) NSString* name;
@end
extern void NSLog(NSString* format, ...);

// Public CallKit enum values and selectors. Object pointers and enum/BOOL
// widths must match the iOS arm64 calling convention.
typedef NSInteger CXHandleType;
enum { CXHandleTypeGeneric = 1, CXHandleTypePhoneNumber = 2 };
typedef NSInteger CXCallEndedReason;
enum { CXCallEndedReasonFailed = 1, CXCallEndedReasonRemoteEnded = 2 };
@interface CXHandle : NSObject
- (instancetype)initWithType:(CXHandleType)type value:(NSString*)value;
@end
@interface CXCallUpdate : NSObject
@property(nonatomic, copy) CXHandle* remoteHandle;
@property(nonatomic) BOOL supportsHolding;
@property(nonatomic) BOOL supportsGrouping;
@property(nonatomic) BOOL supportsUngrouping;
@property(nonatomic) BOOL supportsDTMF;
@end
@interface CXProviderConfiguration : NSObject
- (instancetype)initWithLocalizedName:(NSString*)localizedName;
@property(nonatomic) BOOL supportsVideo;
@property(nonatomic) NSUInteger maximumCallGroups;
@property(nonatomic) NSUInteger maximumCallsPerCallGroup;
@property(nonatomic, copy) NSSet<NSNumber*>* supportedHandleTypes;
@end
@interface CXAction : NSObject
- (void)fulfill;
- (void)fail;
@end
@interface CXCallAction : CXAction
@property(readonly) NSUUID* callUUID;
@end
@interface CXAnswerCallAction : CXCallAction
@end
@interface CXEndCallAction : CXCallAction
@end
@protocol CXProviderDelegate
- (void)providerDidReset:(CXProvider*)provider;
@optional
- (void)provider:(CXProvider*)provider performAnswerCallAction:(CXAnswerCallAction*)action;
- (void)provider:(CXProvider*)provider performEndCallAction:(CXEndCallAction*)action;
- (void)provider:(CXProvider*)provider timedOutPerformingAction:(CXAction*)action;
@end
@interface CXProvider : NSObject
- (instancetype)initWithConfiguration:(CXProviderConfiguration*)configuration;
- (void)setDelegate:(id<CXProviderDelegate>)delegate queue:(dispatch_queue_t)queue;
- (void)reportNewIncomingCallWithUUID:(NSUUID*)uuid
                              update:(CXCallUpdate*)update
                          completion:(void (^)(NSError* error))completion;
- (void)reportCallWithUUID:(NSUUID*)uuid endedAtDate:(NSDate*)date reason:(CXCallEndedReason)reason;
@end
