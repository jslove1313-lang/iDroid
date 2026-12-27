// SPDX-License-Identifier: GPL-3.0-or-later
// The Android phone's messages: a list of people, and each conversation.
#import "App.h"

NSString* NumberKey(NSString* number) {
  NSMutableString* digits = [NSMutableString string];
  for (NSUInteger i = 0; i < number.length; i++) {
    unichar c = [number characterAtIndex:i];
    if (c >= '0' && c <= '9') [digits appendFormat:@"%C", c];
    else if (c > 127 || !strchr("+-(). ", c)) return number;  // a sender's name, not a number
  }
  if (!digits.length) return number;
  return [digits hasPrefix:@"82"] && digits.length > 9 ? [@"0" stringByAppendingString:[digits substringFromIndex:2]] : digits;
}

static NSString* When(long long millis) {
  NSDate* date = [NSDate dateWithTimeIntervalSince1970:millis / 1000.0];
  NSDateFormatter* format = [[NSDateFormatter alloc] init];
  format.locale = [NSLocale localeWithLocaleIdentifier:@"ko_KR"];
  format.dateFormat = [NSCalendar.currentCalendar isDateInToday:date] ? @"a h:mm" : @"M월 d일 a h:mm";
  return [format stringFromDate:date];
}

@implementation TelMessage
@end

@implementation Inbox {
  NSMutableDictionary<NSString*, NSMutableArray<TelMessage*>*>* _threads;
  NSMutableSet<NSString*>* _known;
  NSMutableDictionary<NSString*, TelMessage*>* _sending;
  BOOL _posting;
}

+ (instancetype)shared {
  static Inbox* inbox;
  static dispatch_once_t once;
  dispatch_once(&once, ^{
    inbox = [[Inbox alloc] init];
  });
  return inbox;
}

- (instancetype)init {
  if ((self = [super init])) {
    _threads = [NSMutableDictionary dictionary];
    _known = [NSMutableSet set];
    _sending = [NSMutableDictionary dictionary];
  }
  return self;
}

// Many messages arrive in one go: tell the screens once.
- (void)changed {
  if (_posting) return;
  _posting = YES;
  dispatch_after(dispatch_time(DISPATCH_TIME_NOW, NSEC_PER_SEC / 5), dispatch_get_main_queue(), ^{
    self->_posting = NO;
    [NSNotificationCenter.defaultCenter postNotificationName:@"InboxChanged" object:nil];
  });
}

- (NSMutableArray<TelMessage*>*)thread:(NSString*)key {
  NSMutableArray<TelMessage*>* thread = _threads[key];
  if (!thread) _threads[key] = thread = [NSMutableArray array];
  return thread;
}

- (void)insert:(TelMessage*)message {
  NSMutableArray<TelMessage*>* thread = [self thread:NumberKey(message.number)];
  NSUInteger at = thread.count;
  while (at > 0 && thread[at - 1].time > message.time) at--;
  [thread insertObject:message atIndex:at];
  [self changed];
}

// MSG <id> <in|out> <millis> <number> <name> <text> <new|old>
- (TelMessage*)add:(NSArray<NSString*>*)words {
  if (words.count < 8 || [_known containsObject:words[1]]) return nil;
  [_known addObject:words[1]];
  TelMessage* message = [[TelMessage alloc] init];
  message.ident = words[1];
  message.incoming = [words[2] isEqualToString:@"in"];
  message.time = words[3].longLongValue;
  message.number = Unpacked(words[4]);
  message.name = Unpacked(words[5]);
  message.text = Unpacked(words[6]);
  if (!message.incoming) {
    // The phone's record of what was sent from here takes the place of the placeholder.
    NSMutableArray<TelMessage*>* thread = [self thread:NumberKey(message.number)];
    for (TelMessage* placeholder in thread) {
      if (placeholder.state && [placeholder.text isEqualToString:message.text]) {
        [thread removeObject:placeholder];
        break;
      }
    }
  }
  [self insert:message];
  return message;
}

- (NSArray<NSString*>*)threads {
  return [_threads.allKeys sortedArrayUsingComparator:^NSComparisonResult(NSString* a, NSString* b) {
    long long x = self->_threads[a].lastObject.time, y = self->_threads[b].lastObject.time;
    return x > y ? NSOrderedAscending : x < y ? NSOrderedDescending : NSOrderedSame;
  }];
}

- (NSArray<TelMessage*>*)messagesFor:(NSString*)key {
  return _threads[key] ?: @[];
}

- (void)sending:(NSString*)text to:(NSString*)number request:(NSString*)request {
  TelMessage* message = [[TelMessage alloc] init];
  message.number = number;
  message.text = text;
  message.time = (long long)(NSDate.date.timeIntervalSince1970 * 1000);
  message.state = @"보내는 중…";
  _sending[request] = message;
  [self insert:message];
}

- (void)request:(NSString*)request failed:(NSString*)why {
  TelMessage* message = _sending[request];
  if (!message) return;
  [_sending removeObjectForKey:request];
  message.state = why ? [@"보내지 못함: " stringByAppendingString:why] : @"보냄";
  [self changed];
}
@end

static NSString* TitleFor(NSString* key) {
  for (TelMessage* message in [Inbox.shared messagesFor:key].reverseObjectEnumerator) {
    if (message.name.length) return message.name;
  }
  NSString* number = [Inbox.shared messagesFor:key].lastObject.number;
  return number.length ? number : key.length ? key : @"알 수 없음";
}

@interface Bubble : UITableViewCell
- (void)show:(TelMessage*)message;
@end

@implementation Bubble {
  UIView* _back;
  UILabel* _text;
  UILabel* _when;
  NSArray<NSLayoutConstraint*>* _left;
  NSArray<NSLayoutConstraint*>* _right;
}

- (instancetype)initWithStyle:(UITableViewCellStyle)style reuseIdentifier:(NSString*)identifier {
  if ((self = [super initWithStyle:style reuseIdentifier:identifier])) {
    self.selectionStyle = UITableViewCellSelectionStyleNone;
    _back = [[UIView alloc] init];
    _back.layer.cornerRadius = 18;
    _text = [[UILabel alloc] init];
    _text.numberOfLines = 0;
    _text.font = [UIFont preferredFontForTextStyle:UIFontTextStyleBody];
    _when = [[UILabel alloc] init];
    _when.numberOfLines = 0;
    _when.font = [UIFont preferredFontForTextStyle:UIFontTextStyleCaption2];
    _when.textColor = UIColor.secondaryLabelColor;
    for (UIView* view in @[ _back, _text, _when ]) view.translatesAutoresizingMaskIntoConstraints = NO;
    [self.contentView addSubview:_back];
    [_back addSubview:_text];
    [self.contentView addSubview:_when];
    UIView* page = self.contentView;
    [NSLayoutConstraint activateConstraints:@[
      [_back.topAnchor constraintEqualToAnchor:page.topAnchor constant:4],
      [_back.widthAnchor constraintLessThanOrEqualToAnchor:page.widthAnchor multiplier:0.78],
      [_text.topAnchor constraintEqualToAnchor:_back.topAnchor constant:9],
      [_text.bottomAnchor constraintEqualToAnchor:_back.bottomAnchor constant:-9],
      [_text.leadingAnchor constraintEqualToAnchor:_back.leadingAnchor constant:14],
      [_text.trailingAnchor constraintEqualToAnchor:_back.trailingAnchor constant:-14],
      [_when.topAnchor constraintEqualToAnchor:_back.bottomAnchor constant:2],
      [_when.bottomAnchor constraintEqualToAnchor:page.bottomAnchor constant:-4],
      [_when.widthAnchor constraintLessThanOrEqualToAnchor:page.widthAnchor multiplier:0.85],
    ]];
    _left = @[
      [_back.leadingAnchor constraintEqualToAnchor:page.leadingAnchor constant:14],
      [_when.leadingAnchor constraintEqualToAnchor:page.leadingAnchor constant:20],
    ];
    _right = @[
      [_back.trailingAnchor constraintEqualToAnchor:page.trailingAnchor constant:-14],
      [_when.trailingAnchor constraintEqualToAnchor:page.trailingAnchor constant:-20],
    ];
  }
  return self;
}

- (void)show:(TelMessage*)message {
  [NSLayoutConstraint deactivateConstraints:message.incoming ? _right : _left];
  [NSLayoutConstraint activateConstraints:message.incoming ? _left : _right];
  _back.backgroundColor = message.incoming ? UIColor.secondarySystemBackgroundColor : UIColor.systemBlueColor;
  _text.textColor = message.incoming ? UIColor.labelColor : UIColor.whiteColor;
  _text.text = message.text;
  _when.text = message.state ?: When(message.time);
}
@end

@interface ChatController : UIViewController <UITableViewDataSource>
@property(copy, nonatomic) NSString* key;
@property(copy, nonatomic) NSString* number;
- (instancetype)initWithLink:(Link*)link number:(NSString*)number;
- (void)send:(NSString*)text;
@end

@implementation ChatController {
  Link* _link;
  UITableView* _table;
  UITextField* _field;
}

- (instancetype)initWithLink:(Link*)link number:(NSString*)number {
  if ((self = [super initWithNibName:nil bundle:nil])) {
    _link = link;
    _number = [number copy];
    _key = NumberKey(number);
    self.hidesBottomBarWhenPushed = YES;
  }
  return self;
}

- (void)viewDidLoad {
  [super viewDidLoad];
  self.view.backgroundColor = UIColor.systemBackgroundColor;
  NSString* title = TitleFor(self.key);
  self.title = [title isEqualToString:@"알 수 없음"] || ![Inbox.shared messagesFor:self.key].count ? self.number : title;
  _table = [[UITableView alloc] initWithFrame:CGRectZero style:UITableViewStylePlain];
  _table.dataSource = self;
  _table.separatorStyle = UITableViewCellSeparatorStyleNone;
  _table.keyboardDismissMode = UIScrollViewKeyboardDismissModeInteractive;
  [_table registerClass:Bubble.class forCellReuseIdentifier:@"b"];
  _field = [[UITextField alloc] init];
  _field.borderStyle = UITextBorderStyleRoundedRect;
  _field.placeholder = @"문자 메시지";
  UIButton* send = [UIButton buttonWithType:UIButtonTypeSystem];
  [send setTitle:@"보내기" forState:UIControlStateNormal];
  [send addTarget:self action:@selector(tapped) forControlEvents:UIControlEventTouchUpInside];
  [send setContentHuggingPriority:UILayoutPriorityRequired forAxis:UILayoutConstraintAxisHorizontal];
  [send setContentCompressionResistancePriority:UILayoutPriorityRequired forAxis:UILayoutConstraintAxisHorizontal];
  UIStackView* bar = [[UIStackView alloc] initWithArrangedSubviews:@[ _field, send ]];
  bar.spacing = 10;
  for (UIView* view in @[ _table, bar ]) {
    view.translatesAutoresizingMaskIntoConstraints = NO;
    [self.view addSubview:view];
  }
  UILayoutGuide* safe = self.view.safeAreaLayoutGuide;
  [NSLayoutConstraint activateConstraints:@[
    [_table.topAnchor constraintEqualToAnchor:self.view.topAnchor],
    [_table.leadingAnchor constraintEqualToAnchor:safe.leadingAnchor],
    [_table.trailingAnchor constraintEqualToAnchor:safe.trailingAnchor],
    [_table.bottomAnchor constraintEqualToAnchor:bar.topAnchor constant:-8],
    [bar.leadingAnchor constraintEqualToAnchor:safe.leadingAnchor constant:12],
    [bar.trailingAnchor constraintEqualToAnchor:safe.trailingAnchor constant:-12],
    [bar.bottomAnchor constraintEqualToAnchor:self.view.keyboardLayoutGuide.topAnchor constant:-8],
  ]];
  [NSNotificationCenter.defaultCenter addObserver:self selector:@selector(reload) name:@"InboxChanged" object:nil];
  [NSNotificationCenter.defaultCenter addObserver:self
                                         selector:@selector(bottom)
                                             name:UIKeyboardDidShowNotification
                                           object:nil];
}

- (void)viewDidAppear:(BOOL)animated {
  [super viewDidAppear:animated];
  [self bottom];
}

- (void)reload {
  [_table reloadData];
  [self bottom];
}

- (void)bottom {
  NSInteger rows = [_table numberOfRowsInSection:0];
  if (rows > 0) {
    [_table scrollToRowAtIndexPath:[NSIndexPath indexPathForRow:rows - 1 inSection:0]
                  atScrollPosition:UITableViewScrollPositionBottom
                          animated:NO];
  }
}

- (void)tapped {
  [self send:_field.text];
}

- (void)send:(NSString*)text {
  if (!text.length) return;
  if (!_link.connected) {
    UIAlertController* alert = [UIAlertController alertControllerWithTitle:@"갤럭시에 연결돼 있지 않아요"
                                                                   message:nil
                                                            preferredStyle:UIAlertControllerStyleAlert];
    [alert addAction:[UIAlertAction actionWithTitle:@"확인" style:UIAlertActionStyleDefault handler:nil]];
    [self presentViewController:alert animated:YES completion:nil];
    return;
  }
  NSString* request = NSUUID.UUID.UUIDString;
  [Inbox.shared sending:text to:self.number request:request];
  [_link send:[NSString stringWithFormat:@"SEND %@ %@ %@", request, Packed(self.number), Packed(text)]];
  _field.text = @"";
}

- (NSInteger)tableView:(UITableView*)table numberOfRowsInSection:(NSInteger)section {
  return (NSInteger)[Inbox.shared messagesFor:self.key].count;
}

- (UITableViewCell*)tableView:(UITableView*)table cellForRowAtIndexPath:(NSIndexPath*)path {
  Bubble* cell = [table dequeueReusableCellWithIdentifier:@"b" forIndexPath:path];
  [cell show:[Inbox.shared messagesFor:self.key][(NSUInteger)path.row]];
  return cell;
}
@end

@implementation ThreadsController {
  Link* _link;
  NSArray<NSString*>* _keys;
  UILabel* _empty;
}

- (instancetype)initWithLink:(Link*)link {
  if ((self = [super initWithStyle:UITableViewStylePlain])) {
    _link = link;
    _keys = @[];
    self.title = @"문자";
  }
  return self;
}

- (void)viewDidLoad {
  [super viewDidLoad];
  self.navigationItem.rightBarButtonItem =
      [[UIBarButtonItem alloc] initWithBarButtonSystemItem:UIBarButtonSystemItemCompose target:self action:@selector(compose)];
  _empty = [[UILabel alloc] init];
  _empty.numberOfLines = 0;
  _empty.textAlignment = NSTextAlignmentCenter;
  _empty.textColor = UIColor.secondaryLabelColor;
  [NSNotificationCenter.defaultCenter addObserver:self selector:@selector(reload) name:@"InboxChanged" object:nil];
  [self reload];
}

- (void)reload {
  _keys = Inbox.shared.threads;
  _empty.text = Inbox.shared.problem ?: @"연결되면 갤럭시의 문자가 여기에 보여요.";
  self.tableView.backgroundView = _keys.count ? nil : _empty;
  [self.tableView reloadData];
}

- (void)compose {
  UIAlertController* alert = [UIAlertController alertControllerWithTitle:@"새 문자"
                                                                 message:@"받는 사람 번호"
                                                          preferredStyle:UIAlertControllerStyleAlert];
  [alert addTextFieldWithConfigurationHandler:^(UITextField* field) {
    field.keyboardType = UIKeyboardTypePhonePad;
  }];
  [alert addAction:[UIAlertAction actionWithTitle:@"취소" style:UIAlertActionStyleCancel handler:nil]];
  __weak UIAlertController* weak = alert;
  [alert addAction:[UIAlertAction actionWithTitle:@"다음"
                                            style:UIAlertActionStyleDefault
                                          handler:^(UIAlertAction* action) {
                                            NSString* number = weak.textFields.firstObject.text;
                                            if (number.length) [self openNumber:number];
                                          }]];
  [self presentViewController:alert animated:YES completion:nil];
}

- (void)openNumber:(NSString*)number {
  [self.navigationController popToRootViewControllerAnimated:NO];
  [self.navigationController pushViewController:[[ChatController alloc] initWithLink:_link number:number] animated:YES];
}

- (NSInteger)tableView:(UITableView*)table numberOfRowsInSection:(NSInteger)section {
  return (NSInteger)_keys.count;
}

- (UITableViewCell*)tableView:(UITableView*)table cellForRowAtIndexPath:(NSIndexPath*)path {
  UITableViewCell* cell = [table dequeueReusableCellWithIdentifier:@"t"]
      ?: [[UITableViewCell alloc] initWithStyle:UITableViewCellStyleDefault reuseIdentifier:@"t"];
  NSString* key = _keys[(NSUInteger)path.row];
  TelMessage* last = [Inbox.shared messagesFor:key].lastObject;
  UIListContentConfiguration* content = [UIListContentConfiguration subtitleCellConfiguration];
  content.text = TitleFor(key);
  content.textProperties.font = [UIFont preferredFontForTextStyle:UIFontTextStyleHeadline];
  content.secondaryText = [NSString stringWithFormat:@"%@ · %@", When(last.time), last.text];
  content.secondaryTextProperties.numberOfLines = 2;
  content.secondaryTextProperties.color = UIColor.secondaryLabelColor;
  cell.contentConfiguration = content;
  cell.accessoryType = UITableViewCellAccessoryDisclosureIndicator;
  return cell;
}

- (void)tableView:(UITableView*)table didSelectRowAtIndexPath:(NSIndexPath*)path {
  [table deselectRowAtIndexPath:path animated:YES];
  NSString* key = _keys[(NSUInteger)path.row];
  [self openNumber:[Inbox.shared messagesFor:key].lastObject.number];
}
@end
