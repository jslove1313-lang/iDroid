#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Build only the new CallKit guest on Linux, without Xcode or an Apple SDK.
# Existing upstream iOS guest components are kept as-is. Arm64 (not arm64e)
# is intentional: this is a standalone iOS process, not an injected arm64e
# plugin, and LLVM 18's Mach-O linker supports ordinary arm64.
set -eu
cd "$(dirname "$0")/.."
O=build/guest-cellular
mkdir -p "$O"
W=$(mktemp -d "$O/.callui.XXXXXX")
trap 'rm -rf "$W"' EXIT HUP INT TERM
CC=${CALLUI_CLANG:-clang-18}
if [ -n "${CALLUI_LD64:-}" ]; then
  LD=$CALLUI_LD64
elif command -v ld64.lld-18 >/dev/null 2>&1; then
  LD=ld64.lld-18
else
  LD=/usr/lib/llvm-18/bin/ld64.lld
fi
MIN=18.0
rm -f "$O/idroid-callui"
"$CC" --version
"$LD" --version
python3 guest/cellular/linux/make-imports.py "$W"
"$CC" -target arm64-apple-ios"$MIN" -nostdinc -DIDROID_LINUX_GUEST_BUILD=1 \
  -fobjc-arc -fobjc-exceptions -fblocks -O1 -Wall -Wextra -Werror \
  -c guest/cellular/call-ui.m -o "$W/call-ui.o"
# Explicit imports; no -undefined dynamic_lookup, no SDK binaries, no
# Apple private entitlement or signing key. LLD supplies a real ad-hoc code signature.
"$LD" -arch arm64 -platform_version ios "$MIN" "$MIN" -pie -adhoc_codesign \
  -e _main -o "$W/idroid-callui" "$W/call-ui.o" \
  "$W/Foundation.tbd" "$W/CallKit.tbd" "$W/CoreFoundation.tbd" "$W/objc.tbd" "$W/System.tbd"
python3 guest/cellular/linux/verify-macho.py "$W/idroid-callui"
mv "$W/idroid-callui" "$O/idroid-callui"
ls -l "$O/idroid-callui"
