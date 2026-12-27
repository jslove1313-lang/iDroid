# SPDX-License-Identifier: GPL-3.0-or-later
# Runs the Android bridge on an emulator and goes through calls, messages and contacts, with
# this script in the iOS app's place. Pictures go to build/shots.
# The APK must have been built with TEL_TOKEN as set in this script's environment.
import base64, hashlib, hmac, os, re, socket, subprocess, sys, time
import xml.etree.ElementTree as ET

os.chdir(os.path.join(os.path.dirname(os.path.abspath(__file__)), '..'))
os.makedirs('build/shots', exist_ok=True)
APP = 'dev.tel.bridge'
TOKEN = os.environ['TEL_TOKEN']
fails = []

def adb(*args, check=True):
    r = subprocess.run(['adb', *args], capture_output=True, text=True, timeout=120)
    if check and r.returncode: raise RuntimeError(f'adb {args}: {r.stdout}{r.stderr}')
    return r.stdout
def sh(command, check=True): return adb('shell', command, check=check)
def check(name, cond, detail=''):
    print(('PASS ' if cond else 'FAIL ') + name + ('' if cond else f'  [{detail}]'), flush=True)
    if not cond: fails.append(name)
def shot(name):
    with open(f'build/shots/{name}.png', 'wb') as f:
        f.write(subprocess.run(['adb', 'exec-out', 'screencap', '-p'], capture_output=True).stdout)
def nodes():
    for _ in range(5):
        sh('uiautomator dump /sdcard/ui.xml', check=False)
        try:
            return list(ET.fromstring(sh('cat /sdcard/ui.xml')).iter('node'))
        except (ET.ParseError, RuntimeError):
            time.sleep(2)
    return []
def screen(): return ' | '.join(n.get('text') for n in nodes() if n.get('text'))
def tap(text, tries=5):
    for _ in range(tries):
        for n in nodes():
            if n.get('text', '').startswith(text):
                a, b, c, d = map(int, re.findall(r'\d+', n.get('bounds')))
                sh(f'input tap {(a + c) // 2} {(b + d) // 2}')
                return True
        time.sleep(1)
    print('no button', text, 'on:', screen())
    return False
def resumed():
    return ' '.join(re.findall(r'ResumedActivity.*? (\S+/\S+)', sh('dumpsys activity activities')))
def phone_state():
    """Android's own word on the call: 0 none, 1 ringing, 2 off hook (one value per SIM)."""
    states = [int(x) for x in re.findall(r'mCallState=(\d)', sh('dumpsys telephony.registry'))]
    return max(states) if states else -1
def notes():
    out = sh('dumpsys notification --noredact')
    return ' '.join(re.findall(r'pkg=' + APP + r'.*?(?=NotificationRecord|\Z)', out, re.S))
def wait(cond, seconds=20):
    end = time.time() + seconds
    while time.time() < end:
        value = cond()
        if value: return value
        time.sleep(1)
    return cond()

# --- the iOS app's end of the protocol
def pack(s): return base64.b64encode(s.encode()).decode() if s else '-'
def unpack(s): return '' if s == '-' else base64.b64decode(s).decode()
def open_line(line):
    s = socket.create_connection(('127.0.0.1', 8767), timeout=30)
    s.sendall((line + '\n').encode())
    return s, s.makefile('r', encoding='utf-8')
def mac(key, text): return hmac.new(key.encode(), text.encode(), hashlib.sha256).hexdigest()

class App:
    def __init__(self, key):
        mine = os.urandom(16).hex()
        self.s, self.f = open_line('HELLO ' + mine)
        words = self.f.readline().split()
        assert words[0] == 'HELLO' and words[2] == mac(key, f'bridge {mine} {words[1]}'), words
        self.send('AUTH ' + mac(key, f'app {words[1]} {mine}'))
        assert self.f.readline().strip() == 'OK'
    def send(self, line): self.s.sendall((line + '\n').encode())
    def expect(self, *verbs, seconds=30, where=lambda w: True):
        end = time.time() + seconds
        while time.time() < end:
            self.s.settimeout(max(1, end - time.time()))
            try:
                words = self.f.readline().split()
            except (TimeoutError, socket.timeout):
                self.f = self.s.makefile('r', encoding='utf-8')
                break
            if not words: break
            if words[0] != 'PING': print('   <', ' '.join(words)[:150], flush=True)
            if words[0] in verbs and where(words): return words
        return None

sdk = sh('getprop ro.build.version.sdk').strip()
print('emulator API', sdk)
adb('install', '-g', 'out/TelBridge-calls.apk')
sh('appops set dev.tel.bridge SYSTEM_ALERT_WINDOW allow')
sh('input keyevent KEYCODE_WAKEUP'); sh('wm dismiss-keyguard')
sh(f'am start -W -n {APP}/.Main')
time.sleep(3)

# Texts and contacts come first, while this is not the phone app: Android would give the phone
# app these permissions itself.
shot('1-main')
sh(f'am start -W -n {APP}/.Main'); time.sleep(3)
check('pairing button', tap('iOS 앱 연결'))
time.sleep(2)
code = next((n.get('text') for n in nodes() if re.fullmatch(r'\d{6}', n.get('text', ''))), None)
check('a six digit code is shown', code, screen())
adb('forward', 'tcp:8767', 'tcp:8767')
s, f = open_line('PAIR ' + code)
words = f.readline().split()
check('the code gets a key', words[:1] == ['KEY'], words)
app = App(words[1])
check('session opens', app.expect('IDLE'))

# --- contacts
def content(command): return sh('content ' + command)
content("insert --uri content://com.android.contacts/raw_contacts --bind account_type:n: --bind account_name:n:")
raw = re.findall(r'_id=(\d+)', content('query --uri content://com.android.contacts/raw_contacts --projection _id'))[-1]
data = 'insert --uri content://com.android.contacts/data --bind raw_contact_id:i:' + raw
content(data + " --bind mimetype:s:vnd.android.cursor.item/name --bind \"data1:s:김민지\"")
content(data + " --bind mimetype:s:vnd.android.cursor.item/phone_v2 --bind data1:s:010-5555-6666 --bind data2:i:2")
app.send('CONTACTS')
person = app.expect('CONTACT', 'CONTACTS-ERROR')
check('a contact arrives with its name and number', person and person[0] == 'CONTACT' and unpack(person[1]) == '김민지'
      and person[2].startswith('m:') and unpack(person[2][2:]) == '010-5555-6666', person)
check('contacts end', app.expect('CONTACTS-END'))

# --- messages
adb('emu', 'sms', 'send', '01055556666', 'code 482913 hello')
new = app.expect('MSG', seconds=45, where=lambda w: w[-1] == 'new')
check('a new text is pushed to the app', new and new[2] == 'in' and unpack(new[6]) == 'code 482913 hello', new)
check('with the name from contacts', new and unpack(new[5]) == '김민지', new and unpack(new[5]))
app.send('MESSAGES')
old = app.expect('MSG', where=lambda w: unpack(w[6]) == 'code 482913 hello')
check('the history has it', old and old[-1] == 'old')
check('history ends', app.expect('MESSAGES-END'))
app.send(f'SEND r1 {pack("010-5555-6666")} {pack("on my way 답장")}')
sent = app.expect('SENT', 'FAILED', seconds=45)
check('a text is sent', sent and sent[0] == 'SENT', sent)
check('the phone recorded it', wait(lambda: 'on my way' in content('query --uri content://sms/sent --projection body')))

# Before it is the phone app, the stock call screen is in charge and ours does nothing.
sh('input keyevent KEYCODE_HOME'); time.sleep(2)
adb('emu', 'gsm', 'call', '01000000000')
check('without the role a call still reaches the app', app.expect('RING', where=lambda w: w[2] != '-'))
time.sleep(3)
check('without the role our call screen stays out of it', '걸려 온 전화' not in notes())
adb('emu', 'gsm', 'cancel', '01000000000')
check('and its end', app.expect('END'))
time.sleep(3)

sh(f'am start -W -n {APP}/.Main'); time.sleep(2)
asked = tap('기본 전화 앱으로 켜기'); time.sleep(3)
shot('2-role-request')
print('role dialog:', screen())
for label in ('iOS 전화 브리지',):
    tap(label)
for label in ('Set as default', 'SET AS DEFAULT', 'OK'):
    if tap(label, tries=2): break
time.sleep(3)
holders = sh('cmd role get-role-holders android.app.role.DIALER')
check('the app can become the default phone app from its button', APP in holders, holders)
if APP not in holders:
    sh(f'cmd role add-role-holder android.app.role.DIALER {APP}', check=False); time.sleep(2)
    check('the role can be given at all', APP in sh('cmd role get-role-holders android.app.role.DIALER'))

# --- incoming call, answered from iOS, with another app in front
sh('am start -W -a android.settings.SETTINGS'); time.sleep(3)
front = resumed()
adb('emu', 'gsm', 'call', '01012345678')
ring = app.expect('RING', where=lambda w: w[2] != '-')
check('ringing reaches the app', ring and ring[2].endswith('1012345678'), ring)
time.sleep(4)
shot('3-ringing')
check('the call rings as a notification of ours', '걸려 온 전화' in notes(), notes()[:400])
check('nothing came in front while ringing', resumed() == front, resumed())
app.send('ANSWER ' + ring[1])
check('answered from iOS', app.expect('ACTIVE') and wait(lambda: phone_state() == 2 and '통화 중' in notes()),
      (phone_state(), notes()[:300]))
time.sleep(4)
check('nothing came in front after answering', resumed() == front, resumed())
app.send('HANGUP ' + ring[1])
check('hung up from iOS', app.expect('END') and wait(lambda: phone_state() == 0), phone_state())
time.sleep(3)

# --- a call dialed from iOS: the point of the whole thing
sh('am start -W -a android.settings.SETTINGS'); time.sleep(3)
front = resumed()
sh(f"echo -n '{TOKEN} 11111111-2222-3333-4444-555555555555 01087654321' | timeout 3 nc -u 127.0.0.1 8766", check=False)
out = app.expect('OUT')
check('the dialed call reaches the app', out and out[2] == '01087654321', out)
seen = set()
for _ in range(8):
    seen.add(resumed()); time.sleep(1)
shot('4-dialed-from-ios')
check('no call screen comes in front of the app that was there', seen == {front}, seen)
check('the dialed call has a notification', '거는 중' in notes() or '통화 중' in notes(), notes()[:400])
adb('emu', 'gsm', 'accept', '01087654321', check=False); time.sleep(3)
check('still nothing in front once answered', resumed() == front, resumed())
app.send('HANGUP ' + out[1])
check('dialed call hung up from iOS', app.expect('END') and wait(lambda: phone_state() == 0), phone_state())
time.sleep(3)

# --- dialing on the Android side
sh('am start -W -a android.intent.action.DIAL -d tel:01022223333'); time.sleep(3)
shot('5-dialer')
check('our dial pad takes dial requests', f'{APP}/.Dialer' in resumed(), resumed())
tap('전화 걸기'); time.sleep(5)
shot('6-calling')
check('a call dialed on Android opens our call screen', f'{APP}/.CallScreen' in resumed(), resumed())
tap('키패드'); time.sleep(1)
tap('스피커'); time.sleep(2)
shot('7-keypad')
tap('끊기')
check('hung up on the call screen', wait(lambda: phone_state() == 0), phone_state())
time.sleep(3)

# --- incoming call on a locked phone
sh('input keyevent KEYCODE_SLEEP'); time.sleep(3)
adb('emu', 'gsm', 'call', '01099998888'); time.sleep(8)
shot('8-locked-ringing')
check('a locked phone shows our call screen', f'{APP}/.CallScreen' in resumed(), resumed())
tap('받기')
check('answered on the call screen', wait(lambda: phone_state() == 2), phone_state())
shot('9-active')
tap('끊기')
check('and hung up', wait(lambda: phone_state() == 0), phone_state())

crash_log = adb('logcat', '-d', '-b', 'crash')
crashes = APP in crash_log
check('no crashes', not crashes)
if crashes: print('\n'.join(crash_log.splitlines()[:80]))
print('--- what the bridge logged')
print(adb('logcat', '-d', '-s', 'TelBridge:*')[-4000:])
if fails:
    print(adb('logcat', '-d', '-s', 'AndroidRuntime:E', 'TelBridge:*', 'Telecom:W')[-6000:])
    print('screen:', screen())
print(f'{len(fails)} failed')
sys.exit(1 if fails else 0)
