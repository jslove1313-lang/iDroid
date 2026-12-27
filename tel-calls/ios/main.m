// SPDX-License-Identifier: GPL-3.0-or-later
// "내 폰": the Android phone's calls, messages and contacts on iDroid's iOS. The bridge app on
// Android (tel-calls/android) serves them over loopback.
#import <UIKit/UIKit.h>
#import <UserNotifications/UserNotifications.h>
#import "App.h"

@interface AppDelegate : UIResponder <UIApplicationDelegate, LinkDelegate, UNUserNotificationCenterDelegate>
@property(nonatomic) UITabBarController* tabs;
@end

@implementation AppDelegate {
  Link* _link;
  Calls* _calls;
  ThreadsController* _threads;
  SetupController* _setup;
}

- (BOOL)application:(UIApplication*)application didFinishLaunchingWithOptions:(NSDictionary*)options {
  _link = [[Link alloc] init];
  _link.delegate = self;
  _calls = [[Calls alloc] initWithLink:_link];
  _threads = [[ThreadsController alloc] initWithLink:_link];
  _setup = [[SetupController alloc] initWithLink:_link];
  __weak SetupController* setup = _setup;
  _calls.note = ^(NSString* text) {
    [setup showNote:text];
  };
  UINavigationController* messages = [[UINavigationController alloc] initWithRootViewController:_threads];
  messages.tabBarItem = [[UITabBarItem alloc] initWithTitle:@"문자" image:[UIImage systemImageNamed:@"message.fill"] tag:0];
  UINavigationController* connection = [[UINavigationController alloc] initWithRootViewController:_setup];
  connection.tabBarItem = [[UITabBarItem alloc] initWithTitle:@"연결" image:[UIImage systemImageNamed:@"link"] tag:1];
  self.tabs = [[UITabBarController alloc] init];
  self.tabs.viewControllers = @[ messages, connection ];
  if (![NSUserDefaults.standardUserDefaults stringForKey:@"key"]) self.tabs.selectedIndex = 1;

  UNUserNotificationCenter* center = UNUserNotificationCenter.currentNotificationCenter;
  center.delegate = self;
  BOOL demo = NO;
#if TARGET_OS_SIMULATOR
  demo = NSProcessInfo.processInfo.environment[@"TEL_DEMO_CODE"] != nil;
#endif
  if (!demo) {
    [center requestAuthorizationWithOptions:UNAuthorizationOptionAlert | UNAuthorizationOptionSound
                          completionHandler:^(BOOL granted, NSError* error){
                          }];
  }
  [_calls start];
  [_link start];
#if TARGET_OS_SIMULATOR
  if (demo) [self demo];
#endif
  return YES;
}

#if TARGET_OS_SIMULATOR
// The build's own test on a simulator, against a stand-in bridge: nothing of this is in the app
// for a phone. It goes through the screens so that pictures can be taken of them.
- (void)demo {
  void (^after)(double, dispatch_block_t) = ^(double seconds, dispatch_block_t block) {
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(seconds * NSEC_PER_SEC)), dispatch_get_main_queue(), block);
  };
  after(15, ^{
    [self->_link pairWithCode:NSProcessInfo.processInfo.environment[@"TEL_DEMO_CODE"]];
  });
  after(22, ^{
    [self->_setup syncContacts];
  });
  after(45, ^{
    self.tabs.selectedIndex = 0;
  });
  after(58, ^{
    [self->_threads openNumber:@"010-1111-2222"];
  });
  after(72, ^{
    UINavigationController* messages = self.tabs.viewControllers.firstObject;
    [messages.topViewController performSelector:@selector(send:) withObject:@"네, 곧 갈게요."];
  });
}
#endif

- (void)linkConnected:(BOOL)connected message:(NSString*)message {
  [_setup showState:message];
  if (connected) [_link send:@"MESSAGES"];
}

- (void)linkLine:(NSString*)line {
  NSArray<NSString*>* words = [line componentsSeparatedByString:@" "];
  NSString* verb = words.firstObject;
  Inbox* inbox = Inbox.shared;
  if ([@[ @"RING", @"OUT", @"ACTIVE", @"END", @"IDLE" ] containsObject:verb]) {
    [_calls handle:words];
  } else if ([verb isEqualToString:@"MSG"]) {
    TelMessage* message = [inbox add:words];
    if (message && message.incoming && [words[7] isEqualToString:@"new"]) [self announce:message];
  } else if ([verb isEqualToString:@"MESSAGES-END"]) {
    inbox.problem = nil;
    [inbox changed];
  } else if ([verb isEqualToString:@"MESSAGES-ERROR"] && words.count > 1) {
    inbox.problem = Unpacked(words[1]);
    [inbox changed];
  } else if ([verb isEqualToString:@"SENT"] && words.count > 1) {
    [inbox request:words[1] failed:nil];
  } else if ([verb isEqualToString:@"FAILED"] && words.count > 2) {
    [inbox request:words[1] failed:Unpacked(words[2])];
  } else if ([verb hasPrefix:@"CONTACT"]) {
    [_setup handleContacts:words];
  }
}

- (void)announce:(TelMessage*)message {
  UNMutableNotificationContent* content = [[UNMutableNotificationContent alloc] init];
  content.title = message.name.length ? message.name : message.number;
  content.body = message.text;
  content.sound = UNNotificationSound.defaultSound;
  content.userInfo = @{@"number" : message.number};
  UNNotificationRequest* request = [UNNotificationRequest requestWithIdentifier:message.ident content:content trigger:nil];
  [UNUserNotificationCenter.currentNotificationCenter addNotificationRequest:request withCompletionHandler:nil];
}

- (void)userNotificationCenter:(UNUserNotificationCenter*)center
       willPresentNotification:(UNNotification*)notification
         withCompletionHandler:(void (^)(UNNotificationPresentationOptions))done {
  done(UNNotificationPresentationOptionBanner | UNNotificationPresentationOptionSound);
}

- (void)userNotificationCenter:(UNUserNotificationCenter*)center
    didReceiveNotificationResponse:(UNNotificationResponse*)response
             withCompletionHandler:(void (^)(void))done {
  NSString* number = response.notification.request.content.userInfo[@"number"];
  if (number.length) {
    self.tabs.selectedIndex = 0;
    [_threads openNumber:number];
  }
  done();
}
@end

@interface SceneDelegate : UIResponder <UIWindowSceneDelegate>
@property(nonatomic) UIWindow* window;
@end

@implementation SceneDelegate
- (void)scene:(UIScene*)scene willConnectToSession:(UISceneSession*)session options:(UISceneConnectionOptions*)options {
  if (![scene isKindOfClass:UIWindowScene.class]) return;
  AppDelegate* app = (AppDelegate*)UIApplication.sharedApplication.delegate;
  self.window = [[UIWindow alloc] initWithWindowScene:(UIWindowScene*)scene];
  self.window.rootViewController = app.tabs;
  [self.window makeKeyAndVisible];
}
@end

int main(int argc, char* argv[]) {
  @autoreleasepool {
    return UIApplicationMain(argc, argv, nil, NSStringFromClass(AppDelegate.class));
  }
}
