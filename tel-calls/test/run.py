# SPDX-License-Identifier: GPL-3.0-or-later
# Runs the bridge's call server (CallServer.java) against a stand-in for the iOS app.
import os, subprocess, socket, sys, tempfile, time
here = os.path.dirname(os.path.abspath(__file__))
classes = tempfile.mkdtemp()
subprocess.run(['javac', '-d', classes, os.path.join(here, '..', 'android', 'CallServer.java'),
                os.path.join(here, 'Harness.java')], check=True)
p = subprocess.Popen(['java', '-cp', classes, 'dev.tel.bridge.Harness'], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)
assert p.stdout.readline().strip() == 'READY'
fails = []
def check(name, cond):
    print(('PASS ' if cond else 'FAIL ') + name)
    if not cond: fails.append(name)
def say(c): p.stdin.write(c+'\n'); p.stdin.flush()
def send(line):
    s = socket.create_connection(('127.0.0.1',8767), timeout=3)
    s.sendall((line+'\n').encode())
    return s, s.makefile('r')
def connect(key): return send('HELLO '+key)
def closed(f):
    try: return f.readline() == ''
    except ConnectionResetError: return True
def phone():  # next action the server asked the phone to do
    return p.stdout.readline().strip()

s,f = send('PAIR'); check('no key before the button', f.readline().strip()=='DENIED' and closed(f))
s,f = connect('null'); check('HELLO denied while nothing is paired', f.readline().strip()=='DENIED' and closed(f))
s,f = send('garbage'); check('garbage denied', f.readline().strip()=='DENIED' and closed(f))
say('button'); assert phone()=='OK'
s,f = send('PAIR'); k = f.readline().split(); check('button gives a key', k[0]=='KEY' and len(k[1])==32); key=k[1]
check('paired client is told the state', f.readline().strip()=='IDLE')
sx,fx = send('PAIR'); check('the button works once', fx.readline().strip()=='DENIED' and closed(fx))
sx,fx = connect('wrong'); check('wrong key denied', fx.readline().strip()=='DENIED' and closed(fx))
s,f = connect(key); check('idle on reconnect with key', f.readline().strip()=='IDLE')
say('ringing -'); r = f.readline().split(); check('ring without number', r[0]=='RING' and r[2]=='-'); cid=r[1]
say('ringing 01012345678'); r=f.readline().split(); check('number arrives later, same id', r==['RING',cid,'01012345678'])
s.sendall(b'ANSWER 00000000-0000-0000-0000-000000000000\n'); s.sendall(f'ANSWER {cid}\n'.encode()); check('only the right id answers', phone()=='PHONE answer')
say('answered'); check('active', f.readline().split()==['ACTIVE',cid])
s2,f2 = connect(key)
check('reconnect gets ring', f2.readline().split()==['RING',cid,'01012345678'])
check('reconnect gets active', f2.readline().split()==['ACTIVE',cid])
check('old client dropped', closed(f))
s2.sendall(f'HANGUP {cid}\n'.encode()); check('hang up', phone()=='PHONE hangup')
say('idle'); check('end', f2.readline().split()==['END',cid])
say('answered'); say('idle')   # outgoing call: nothing to report
say('ringing +821012345678'); r=f2.readline().split(); check('outgoing call was silent; next ring has new id', r[0]=='RING' and r[1]!=cid and r[2]=='+821012345678')
say('idle'); f2.readline()
say('out 01011112222'); r=f2.readline().split(); check('dialed call is shown', r[0]=='OUT' and r[2]=='01011112222'); oid=r[1]
say('answered')  # already counted as active: no ACTIVE line
s3,f3 = connect(key); check('reconnect gets the dialed call, not a ring', f3.readline().split()==['OUT',oid,'01011112222'])
s3.sendall(f'ANSWER {oid}\nHANGUP {oid}\n'.encode()); check('a dialed call can only be hung up', phone()=='PHONE hangup')
say('idle'); check('dialed call ends with nothing in between', f3.readline().split()==['END',oid])
say('ringing 0212345678'); r=f3.readline().split(); check('incoming works after a dialed call', r[0]=='RING' and r[2]=='0212345678')
say('idle'); f3.readline()
s2 = s3; f2 = f3
s2.settimeout(25); t=time.time(); check('keepalive ping', f2.readline().strip()=='PING')
say('quit'); p.wait(timeout=10)
sys.exit(1 if fails else 0)
