#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Runs the iOS app on a simulator against test/fake_bridge.py, takes pictures of its screens into
# build/shots, and fails unless the app paired, fetched, copied the contacts and sent a message.
set -euo pipefail
cd "$(dirname "$0")/.."
python3 build_ipa.py --simulator
mkdir -p build/shots
UDID=$(xcrun simctl list devices available -j | python3 -c '
import json, sys
found = [(runtime, d["udid"]) for runtime, devices in json.load(sys.stdin)["devices"].items()
         if "iOS" in runtime for d in devices if d["name"].startswith("iPhone")]
print(sorted(found)[-1][1])')
xcrun simctl boot "$UDID"
xcrun simctl bootstatus "$UDID"
python3 -u test/fake_bridge.py > build/bridge.log 2>&1 &
BRIDGE=$!
trap 'kill $BRIDGE || true' EXIT
xcrun simctl install "$UDID" build/ipa/Payload/Calls.app
xcrun simctl privacy "$UDID" grant contacts dev.tel.calls
SIMCTL_CHILD_TEL_DEMO_CODE=123456 xcrun simctl launch "$UDID" dev.tel.calls
shot() { sleep "$1"; xcrun simctl io "$UDID" screenshot "build/shots/$2.png"; }
# The demo (ios/main.m) pairs after 15 s, copies contacts at 22 s, shows the messages at 45 s,
# opens a conversation at 58 s and sends at 72 s.
shot 8 1-connect
shot 28 2-contacts-copied
shot 16 3-messages
shot 14 4-chat
shot 14 5-sent
xcrun simctl launch "$UDID" com.apple.MobileAddressBook
shot 25 6-contacts-app
cat build/bridge.log
for wanted in 'GOT PAIR right' 'GOT AUTH' 'GOT MESSAGES' 'GOT CONTACTS' 'GOT SEND 010-1111-2222'; do
  grep -q "$wanted" build/bridge.log || { echo "missing: $wanted"; exit 1; }
done
xcrun simctl spawn "$UDID" log show --last 3m --predicate 'eventMessage CONTAINS "TEL contacts"' | grep 'TEL contacts'
