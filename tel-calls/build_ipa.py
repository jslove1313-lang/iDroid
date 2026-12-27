#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Builds out/GalaxyCalls.ipa, the iOS side, with Xcode (GitHub's macOS runners have it).

The app is left unsigned: iDroid's installer signs it. With --simulator the app is built for
Xcode's simulator instead, to test it there, and left in build/ipa/Payload/Calls.app.
"""
import glob
import os
import platform
import plistlib
import shutil
import subprocess
import sys
import wave
import zipfile

os.chdir(os.path.dirname(os.path.abspath(__file__)))
BUILD = 'build/ipa'
APP = BUILD + '/Payload/Calls.app'
shutil.rmtree(BUILD, ignore_errors=True)
os.makedirs(APP)
os.makedirs('out', exist_ok=True)

simulator = '--simulator' in sys.argv
sdk = 'iphonesimulator' if simulator else 'iphoneos'
# A phone is arm64; a simulator has the Mac's own processor.
target = (platform.machine() if simulator else 'arm64') + '-apple-ios17.0' + ('-simulator' if simulator else '')
command = ['xcrun', '--sdk', sdk, 'clang', '-target', target, '-fobjc-arc', '-O1', '-Wall', '-Werror',
           '-o', APP + '/Calls'] + sorted(glob.glob('ios/*.m'))
for name in ('Foundation', 'CoreGraphics', 'UIKit', 'CallKit', 'AVFAudio', 'Contacts', 'UserNotifications'):
    command += ['-framework', name]
if not simulator:
    command.append('-Wl,-no_adhoc_codesign')
subprocess.run(command, check=True)

with open('ios/Info.plist', 'rb') as f:
    info = plistlib.load(f)
if simulator:
    info['CFBundleSupportedPlatforms'] = ['iPhoneSimulator']
with open(APP + '/Info.plist', 'wb') as f:
    plistlib.dump(info, f, fmt=plistlib.FMT_BINARY)

# The ringtone: the Android phone rings, iOS stays quiet.
with wave.open(APP + '/silent.wav', 'wb') as w:
    w.setnchannels(1)
    w.setsampwidth(2)
    w.setframerate(8000)
    w.writeframes(bytes(16000))

if not simulator:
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
