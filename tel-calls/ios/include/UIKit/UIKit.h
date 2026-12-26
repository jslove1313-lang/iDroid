#import <Foundation/Foundation.h>
@interface UIResponder : NSObject
@end
@interface UIApplication : UIResponder
@property(class, readonly, strong) UIApplication* sharedApplication;
@property(readonly, weak) id delegate;
@end
@protocol UIApplicationDelegate <NSObject>
@end
@interface UIScene : UIResponder
@end
@interface UIWindowScene : UIScene
@end
@interface UISceneSession : NSObject
@end
@interface UISceneConnectionOptions : NSObject
@end
@protocol UISceneDelegate <NSObject>
@end
@protocol UIWindowSceneDelegate <UISceneDelegate>
@end
@interface UIColor : NSObject
@property(class, readonly, strong) UIColor* systemBackgroundColor;
@end
@interface NSLayoutConstraint : NSObject
+ (void)activateConstraints:(NSArray*)c;
@end
@interface NSLayoutAnchor : NSObject
- (NSLayoutConstraint*)constraintEqualToAnchor:(NSLayoutAnchor*)a;
- (NSLayoutConstraint*)constraintEqualToAnchor:(NSLayoutAnchor*)a constant:(CGFloat)c;
@end
@interface UIView : UIResponder
@property(copy) UIColor* backgroundColor;
@property BOOL translatesAutoresizingMaskIntoConstraints;
@property(readonly, strong) NSLayoutAnchor* centerYAnchor;
@property(readonly, strong) NSLayoutAnchor* leadingAnchor;
@property(readonly, strong) NSLayoutAnchor* trailingAnchor;
- (void)addSubview:(UIView*)v;
@end
typedef enum NSTextAlignment : NSInteger { NSTextAlignmentCenter = 1 } NSTextAlignment;
@interface UILabel : UIView
@property NSInteger numberOfLines;
@property NSTextAlignment textAlignment;
@property(copy) NSString* text;
@end
@interface UIViewController : UIResponder
@property(strong) UIView* view;
@end
@interface UIWindow : UIView
- (instancetype)initWithWindowScene:(UIWindowScene*)s;
@property(strong) UIViewController* rootViewController;
- (void)makeKeyAndVisible;
@end
int UIApplicationMain(int c, char** v, NSString* p, NSString* d);
