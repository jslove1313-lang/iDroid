# SPDX-License-Identifier: GPL-3.0-or-later
# Stands in for the Android bridge while the iOS app runs on a simulator. It speaks the protocol
# of android/CallServer.java, and prints what the app asks of it.
import base64, hashlib, hmac, os, socket, sys, threading, time

CODE, KEY = '123456', 'k' * 32

def pack(s): return base64.b64encode(s.encode()).decode() if s else '-'
def unpack(s): return '' if s == '-' else base64.b64decode(s).decode()
def mac(text): return hmac.new(KEY.encode(), text.encode(), hashlib.sha256).hexdigest()
def log(*a): print(*a, flush=True)

now = int(time.time() * 1000)
def message(ident, way, ago, number, name, text, age='old'):
    return f'MSG {ident} {way} {now - ago * 60000} {pack(number)} {pack(name)} {pack(text)} {age}'

HISTORY = [
    message('s1', 'in', 300, '15881234', '', '[Web발신]\n인증번호 [482913]를 입력해 주세요.'),
    message('s2', 'in', 45, '01011112222', '김민지', '오늘 저녁 7시에 보는 거 맞지?'),
    message('s3', 'out', 40, '010-1111-2222', '김민지', '응 맞아! 역 앞에서 보자'),
    message('s4', 'in', 3, '+821011112222', '김민지', '좋아. 나 조금 일찍 도착할 것 같아. 먼저 들어가 있을게, 천천히 와.'),
]
PEOPLE = [('김민지', 'm:' + pack('010-1111-2222')), ('박서준', 'm:' + pack('010-3333-4444')),
          ('우리집', 'h:' + pack('02-555-1234'))]

def serve(client):
    f = client.makefile('r', encoding='utf-8')
    send = lambda line: client.sendall((line + '\n').encode())
    first = f.readline().split()
    if not first: return
    if first[0] == 'PAIR':
        log('GOT PAIR', 'right' if first[1] == CODE else 'wrong')
        send('KEY ' + KEY if first[1] == CODE else 'DENIED')
        return
    nonce = os.urandom(16).hex()
    send(f'HELLO {nonce} {mac(f"bridge {first[1]} {nonce}")}')
    if f.readline().strip() != 'AUTH ' + mac(f'app {nonce} {first[1]}'):
        log('GOT bad AUTH'); send('DENIED'); return
    log('GOT AUTH'); send('OK'); send('IDLE')
    for line in f:
        words = line.split()
        if words[0] == 'MESSAGES':
            log('GOT MESSAGES')
            for m in HISTORY: send(m)
            send('MESSAGES-END')
        elif words[0] == 'CONTACTS':
            log('GOT CONTACTS')
            for name, number in PEOPLE: send(f'CONTACT {pack(name)} {number}')
            send(f'CONTACTS-END {len(PEOPLE)}')
        elif words[0] == 'SEND':
            log('GOT SEND', unpack(words[2]), unpack(words[3]))
            send('SENT ' + words[1])
        else:
            log('GOT', line.strip())

server = socket.socket()
server.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
server.bind(('127.0.0.1', 8767))
server.listen()
log('READY')
while True:
    client, _ = server.accept()
    threading.Thread(target=serve, args=(client,), daemon=True).start()
