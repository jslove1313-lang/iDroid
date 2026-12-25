#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later

# Builds the daemon that shows the phone's SIM cards in the status bar (guest/cellular, arm64e,
# iOS SDK) into build/guest-cellular/idroid-cellular, ad hoc signed with its entitlements. The
# app puts it into the root's /usr/libexec while its setting is on (GuestFiles) and fwprep
# registers its job. It is put in its place only once it is signed.
set -eu
cd "$(dirname "$0")/.."
O=build/guest-cellular
mkdir -p "$O"
T="$O/idroid-cellular.new"
C="$O/idroid-callui.new"
rm -f "$T" "$C"
trap 'rm -f "$T" "$C"' EXIT
if [ "${IDROID_CALL_UI_ONLY:-0}" != 1 ]; then
  xcrun -sdk iphoneos clang -arch arm64e -miphoneos-version-min="${IOS_CELLULAR_MIN_VERSION:-27.0}" -O1 -Wall -fobjc-arc \
    -framework Foundation guest/cellular/idroid-cellular.m -o "$T"
  codesign -f -s - --entitlements guest/cellular/entitlements.plist "$T"
  mv "$T" "$O/idroid-cellular"
fi
# Isolate CallKit from the existing status bar daemon: a CallKit startup failure
# must never take SIM publication down with it.
xcrun -sdk iphoneos clang -arch arm64e -miphoneos-version-min="${IOS_CELLULAR_MIN_VERSION:-27.0}" -O1 -Wall -fobjc-arc \
  -framework Foundation -framework CallKit guest/cellular/call-ui.m -o "$C"
codesign -f -s - "$C"
mv "$C" "$O/idroid-callui"
ls -l "$O/idroid-callui"
