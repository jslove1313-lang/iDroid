// SPDX-License-Identifier: GPL-3.0-or-later
// Connecting to the Android phone, and copying its contacts into iOS's Contacts.
#import "App.h"
#import <Contacts/Contacts.h>

// The identifiers of the contacts this app has made, so that it only ever replaces its own.
static NSString* const kCopied = @"contactIds";

@implementation SetupController {
  Link* _link;
  UILabel* _state;
  UITextField* _code;
  UILabel* _contacts;
  UILabel* _note;
  NSMutableArray<NSArray<NSString*>*>* _incoming;
  NSString* _stateText;
}

- (instancetype)initWithLink:(Link*)link {
  if ((self = [super initWithNibName:nil bundle:nil])) {
    _link = link;
    _stateText = @"갤럭시 브리지에 연결하는 중…";
    self.title = @"연결";
    _state = [self label:UIFontTextStyleHeadline];
    _contacts = [self label:UIFontTextStyleFootnote];
    _note = [self label:UIFontTextStyleFootnote];
  }
  return self;
}

- (UILabel*)label:(UIFontTextStyle)style {
  UILabel* label = [[UILabel alloc] init];
  label.numberOfLines = 0;
  label.font = [UIFont preferredFontForTextStyle:style];
  return label;
}

- (UIButton*)button:(NSString*)title action:(SEL)action {
  UIButton* button = [UIButton buttonWithConfiguration:UIButtonConfiguration.filledButtonConfiguration primaryAction:nil];
  [button setTitle:title forState:UIControlStateNormal];
  [button addTarget:self action:action forControlEvents:UIControlEventTouchUpInside];
  return button;
}

- (void)viewDidLoad {
  [super viewDidLoad];
  self.view.backgroundColor = UIColor.systemBackgroundColor;
  _state.text = _stateText;
  _code = [[UITextField alloc] init];
  _code.borderStyle = UITextBorderStyleRoundedRect;
  _code.placeholder = @"갤럭시에 뜬 6자리 번호";
  _code.keyboardType = UIKeyboardTypeNumberPad;
  _code.textAlignment = NSTextAlignmentCenter;
  _code.font = [UIFont preferredFontForTextStyle:UIFontTextStyleTitle2];
  UILabel* help = [self label:UIFontTextStyleFootnote];
  help.textColor = UIColor.secondaryLabelColor;
  help.text = @"연락처는 갤럭시 → iOS 한 방향으로 복사해요. 다시 가져오면 이전에 복사한 것만 새로 바꿔요.\n\n긴급전화는 갤럭시 전화 앱을 사용하세요.";
  UIStackView* stack = [[UIStackView alloc] initWithArrangedSubviews:@[
    _state, _code, [self button:@"연결" action:@selector(connect)],
    [self button:@"갤럭시 연락처 가져오기" action:@selector(syncContacts)], _contacts, _note, help
  ]];
  stack.axis = UILayoutConstraintAxisVertical;
  stack.spacing = 16;
  UIScrollView* scroll = [[UIScrollView alloc] init];
  scroll.keyboardDismissMode = UIScrollViewKeyboardDismissModeInteractive;
  for (UIView* view in @[ scroll, stack ]) view.translatesAutoresizingMaskIntoConstraints = NO;
  [self.view addSubview:scroll];
  [scroll addSubview:stack];
  [NSLayoutConstraint activateConstraints:@[
    [scroll.topAnchor constraintEqualToAnchor:self.view.safeAreaLayoutGuide.topAnchor],
    [scroll.bottomAnchor constraintEqualToAnchor:self.view.keyboardLayoutGuide.topAnchor],
    [scroll.leadingAnchor constraintEqualToAnchor:self.view.leadingAnchor],
    [scroll.trailingAnchor constraintEqualToAnchor:self.view.trailingAnchor],
    [stack.topAnchor constraintEqualToAnchor:scroll.contentLayoutGuide.topAnchor constant:24],
    [stack.bottomAnchor constraintEqualToAnchor:scroll.contentLayoutGuide.bottomAnchor constant:-24],
    [stack.leadingAnchor constraintEqualToAnchor:scroll.frameLayoutGuide.leadingAnchor constant:24],
    [stack.trailingAnchor constraintEqualToAnchor:scroll.frameLayoutGuide.trailingAnchor constant:-24],
  ]];
}

- (void)showState:(NSString*)state {
  _stateText = state;
  _state.text = state;
}

- (void)showNote:(NSString*)note {
  _note.text = note;
}

- (void)connect {
  if (_code.text.length != 6) {
    [self showState:@"갤럭시에 뜬 번호 6자리를 입력해 주세요."];
    return;
  }
  [self showState:@"연결하는 중…"];
  [_link pairWithCode:_code.text];
  _code.text = @"";
  [_code resignFirstResponder];
}

- (void)say:(NSString*)text {
  dispatch_async(dispatch_get_main_queue(), ^{
    self->_contacts.text = text;
  });
}

- (void)syncContacts {
  if (!_link.connected) {
    [self say:@"먼저 갤럭시에 연결해 주세요."];
    return;
  }
  _incoming = [NSMutableArray array];
  [self say:@"갤럭시에서 읽는 중…"];
  [_link send:@"CONTACTS"];
}

- (void)handleContacts:(NSArray<NSString*>*)words {
  if (!_incoming) return;
  if ([words[0] isEqualToString:@"CONTACT"]) {
    [_incoming addObject:words];
  } else if ([words[0] isEqualToString:@"CONTACTS-ERROR"] && words.count > 1) {
    _incoming = nil;
    [self say:Unpacked(words[1])];
  } else if ([words[0] isEqualToString:@"CONTACTS-END"]) {
    NSArray<NSArray<NSString*>*>* people = _incoming;
    _incoming = nil;
    if (!people.count) {
      [self say:@"갤럭시에서 가져올 연락처가 없어요."];
      return;
    }
    [self say:[NSString stringWithFormat:@"연락처 %lu명을 복사하는 중…", (unsigned long)people.count]];
    CNContactStore* store = [[CNContactStore alloc] init];
    [store requestAccessForEntityType:CNEntityTypeContacts
                    completionHandler:^(BOOL granted, NSError* error) {
                      if (!granted) {
                        [self say:@"iOS 설정 → 앱 → 내 폰 → 연락처에서 접근을 허용해 주세요."];
                        return;
                      }
                      dispatch_async(dispatch_get_main_queue(), ^{
                        [self place:people into:store];
                      });
                    }];
  }
}

// On the phone if there is such a place; an online account only if the user agrees.
- (void)place:(NSArray<NSArray<NSString*>*>*)people into:(CNContactStore*)store {
  for (CNContainer* container in [store containersMatchingPredicate:nil error:nil]) {
    if (container.type == CNContainerTypeLocal) {
      [self write:people into:store container:container.identifier];
      return;
    }
  }
  UIAlertController* ask = [UIAlertController
      alertControllerWithTitle:@"온라인 계정에 저장할까요?"
                       message:@"iOS의 기본 연락처가 온라인 계정이라, 복사하면 그 계정에도 올라가요."
                preferredStyle:UIAlertControllerStyleAlert];
  [ask addAction:[UIAlertAction actionWithTitle:@"취소"
                                          style:UIAlertActionStyleCancel
                                        handler:^(UIAlertAction* action) {
                                          [self say:@"연락처를 복사하지 않았어요."];
                                        }]];
  [ask addAction:[UIAlertAction actionWithTitle:@"저장"
                                          style:UIAlertActionStyleDefault
                                        handler:^(UIAlertAction* action) {
                                          [self write:people into:store container:nil];
                                        }]];
  [self presentViewController:ask animated:YES completion:nil];
}

- (void)write:(NSArray<NSArray<NSString*>*>*)people into:(CNContactStore*)store container:(NSString*)container {
  dispatch_async(dispatch_get_global_queue(QOS_CLASS_USER_INITIATED, 0), ^{
    NSUserDefaults* defaults = NSUserDefaults.standardUserDefaults;
    NSSet<NSString*>* before = [NSSet setWithArray:[defaults stringArrayForKey:kCopied] ?: @[]];
    CNSaveRequest* save = [[CNSaveRequest alloc] init];
    if (before.count) {
      CNContactFetchRequest* all = [[CNContactFetchRequest alloc] initWithKeysToFetch:@[ CNContactIdentifierKey ]];
      all.unifyResults = NO;
      [store enumerateContactsWithFetchRequest:all
                                         error:nil
                                    usingBlock:^(CNContact* contact, BOOL* stop) {
                                      if ([before containsObject:contact.identifier]) {
                                        [save deleteContact:[contact mutableCopy]];
                                      }
                                    }];
    }
    NSDictionary<NSString*, NSString*>* labels = @{
      @"m" : CNLabelPhoneNumberMobile,
      @"h" : CNLabelHome,
      @"w" : CNLabelWork,
      @"o" : CNLabelOther
    };
    NSMutableArray<CNMutableContact*>* made = [NSMutableArray array];
    for (NSArray<NSString*>* words in people) {
      CNMutableContact* contact = [[CNMutableContact alloc] init];
      // A Korean name is kept whole, family name first.
      contact.familyName = Unpacked(words[1]);
      NSMutableArray* numbers = [NSMutableArray array];
      for (NSUInteger i = 2; i < words.count; i++) {
        NSArray<NSString*>* pair = [words[i] componentsSeparatedByString:@":"];
        if (pair.count != 2) continue;
        CNPhoneNumber* number = [CNPhoneNumber phoneNumberWithStringValue:Unpacked(pair[1])];
        [numbers addObject:[CNLabeledValue labeledValueWithLabel:labels[pair[0]] ?: CNLabelOther value:number]];
      }
      contact.phoneNumbers = numbers;
      [save addContact:contact toContainerWithIdentifier:container];
      [made addObject:contact];
    }
    NSError* error = nil;
    if (![store executeSaveRequest:save error:&error]) {
      [self say:[@"연락처 저장 오류: " stringByAppendingString:error.localizedDescription ?: @""]];
      return;
    }
    [defaults setObject:[made valueForKey:@"identifier"] forKey:kCopied];
    NSLog(@"TEL contacts %lu", (unsigned long)made.count);
    [self say:[NSString stringWithFormat:@"연락처 %lu명을 iOS 연락처에 복사했어요.", (unsigned long)made.count]];
  });
}
@end
