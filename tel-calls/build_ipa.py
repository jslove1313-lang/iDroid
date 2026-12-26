#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Builds out/GalaxyCalls.ipa, the iOS side, on Linux: clang and ld64.lld, no Mac and no SDK.

ios/include declares by hand just the public API names that ios/main.m uses; nothing there is
copied from Apple's SDK. The app is left unsigned: iDroid's installer signs it.
"""
import os
import plistlib
import shutil
import subprocess
import wave
import zipfile

os.chdir(os.path.dirname(os.path.abspath(__file__)))
BUILD = 'build/ipa'
APP = BUILD + '/Payload/Calls.app'
shutil.rmtree(BUILD, ignore_errors=True)
os.makedirs(APP)
os.makedirs('out', exist_ok=True)

clang = shutil.which('clang-18') or 'clang'
linker = shutil.which('ld64.lld-18') or shutil.which('ld64.lld')
if not linker:
    raise SystemExit('ld64.lld is missing (Ubuntu package lld-18)')
subprocess.run([clang, '-target', 'arm64-apple-ios17.0', '-fobjc-runtime=ios-17.0', '-nostdlibinc',
                '-Iios/include', '-fobjc-arc', '-fblocks', '-fno-stack-protector', '-O1', '-Wall', '-Werror',
                '-Wno-objc-root-class', '-c', 'ios/main.m', '-o', BUILD + '/main.o'], check=True)

# Which library holds a symbol is the SDK's knowledge, which we do not have: every symbol is
# looked up at run time in whatever is loaded (dynamic_lookup). The stubs only name what to load.
frameworks = '/System/Library/Frameworks/'
stubs = []
for path in ['/usr/lib/libSystem.B.dylib', '/usr/lib/libobjc.A.dylib'] + [
        frameworks + n + '.framework/' + n for n in ('CoreFoundation', 'Foundation', 'UIKit', 'CallKit', 'AVFAudio')]:
    text = f"--- !tapi-tbd\ntbd-version: 4\ntargets: [ arm64-ios ]\ninstall-name: '{path}'\n"
    if path.endswith('libSystem.B.dylib'):
        text += "exports:\n  - targets: [ arm64-ios ]\n    symbols: [ 'dyld_stub_binder' ]\n"
    name = BUILD + '/' + os.path.basename(path).split('.')[0] + '.tbd'
    with open(name, 'w') as f:
        f.write(text + '...\n')
    stubs.append(name)

subprocess.run([linker, '-arch', 'arm64', '-undefined', 'dynamic_lookup', '-platform_version', 'ios',
                '17.0', '26.0', '-o', APP + '/Calls', BUILD + '/main.o'] + stubs, check=True)
with open('ios/Info.plist', 'rb') as f:
    info = plistlib.load(f)
with open(APP + '/Info.plist', 'wb') as f:
    plistlib.dump(info, f, fmt=plistlib.FMT_BINARY)

# The ringtone: the Android phone rings, iOS stays quiet.
with wave.open(APP + '/silent.wav', 'wb') as w:
    w.setnchannels(1)
    w.setsampwidth(2)
    w.setframerate(8000)
    w.writeframes(bytes(16000))

with zipfile.ZipFile('out/GalaxyCalls.ipa', 'w') as z:
    for name, mode in (('Payload/', 0o40755), ('Payload/Calls.app/', 0o40755),
                       ('Payload/Calls.app/Calls', 0o100755), ('Payload/Calls.app/Info.plist', 0o100644),
                       ('Payload/Calls.app/silent.wav', 0o100644)):
        entry = zipfile.ZipInfo(name, (2026, 1, 1, 0, 0, 0))
        entry.external_attr = mode << 16
        entry.compress_type = zipfile.ZIP_DEFLATED
        data = b''
        if not name.endswith('/'):
            with open(BUILD + '/' + name, 'rb') as f:
                data = f.read()
        z.writestr(entry, data)
print('built out/GalaxyCalls.ipa')
