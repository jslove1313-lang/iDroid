// SPDX-License-Identifier: GPL-3.0-or-later
#import <UIKit/UIKit.h>

/** Base64, or "-" for nothing: a field of the bridge's lines is never empty. */
NSString* Packed(NSString* s);
NSString* Unpacked(NSString* s);
/** One person's messages go under one key, however the number is written. */
NSString* NumberKey(NSString* number);

/** The connection to the bridge app on Android. Its delegate is called on the main queue. */
@protocol LinkDelegate <NSObject>
- (void)linkConnected:(BOOL)connected message:(NSString*)message;
- (void)linkLine:(NSString*)line;
@end

@interface Link : NSObject
@property(weak, nonatomic) id<LinkDelegate> delegate;
@property(readonly) BOOL connected;
- (void)start;
- (void)send:(NSString*)line;
- (void)pairWithCode:(NSString*)code;
@end

/** The phone's calls on iOS's call screen. */
@interface Calls : NSObject
- (instancetype)initWithLink:(Link*)link;
- (void)start;
- (void)handle:(NSArray<NSString*>*)words;
@property(copy, nonatomic) void (^note)(NSString* text);
@end

@interface TelMessage : NSObject
@property(copy, nonatomic) NSString* ident;
@property(copy, nonatomic) NSString* number;
@property(copy, nonatomic) NSString* name;
@property(copy, nonatomic) NSString* text;
@property(nonatomic) BOOL incoming;
@property(nonatomic) long long time;  // milliseconds since 1970
@property(copy, nonatomic) NSString* state;  // set on one being sent from here
@end

/** The messages, kept in memory only and posted as "InboxChanged". */
@interface Inbox : NSObject
+ (instancetype)shared;
@property(copy, nonatomic) NSString* problem;
- (TelMessage*)add:(NSArray<NSString*>*)words;  // an MSG line; nil if already known
- (NSArray<NSString*>*)threads;              // keys, the latest first
- (NSArray<TelMessage*>*)messagesFor:(NSString*)key;
- (void)sending:(NSString*)text to:(NSString*)number request:(NSString*)request;
- (void)request:(NSString*)request failed:(NSString*)why;  // why is nil when it was sent
- (void)changed;
@end

@interface ThreadsController : UITableViewController
- (instancetype)initWithLink:(Link*)link;
- (void)openNumber:(NSString*)number;
@end

/** Connecting, contacts, and what became of the last call. */
@interface SetupController : UIViewController
- (instancetype)initWithLink:(Link*)link;
- (void)showState:(NSString*)state;
- (void)showNote:(NSString*)note;
- (void)handleContacts:(NSArray<NSString*>*)words;
- (void)syncContacts;
@end
