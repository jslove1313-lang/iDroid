#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Builds out/TelBridge-calls.apk, the Android side. Needs ANDROID_HOME and TEL_TOKEN.
set -euo pipefail
cd "$(dirname "$0")"
[[ "${TEL_TOKEN:-}" =~ ^[A-Za-z0-9]{16,64}$ ]] || { echo "Set the TEL_TOKEN secret: 16-64 letters or digits"; exit 1; }
KEYSTORE=${KEYSTORE:-$PWD/../debug.keystore}
rm -rf build/apk && mkdir -p build/apk/gen build/apk/obj build/apk/dex out
printf 'package dev.tel.bridge;\nfinal class Token { static final String VALUE = "%s"; }\n' "$TEL_TOKEN" > build/apk/gen/Token.java
BT=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -n 1)
JAR=$(ls -d "$ANDROID_HOME"/platforms/android-3[5-9]*/android.jar | sort -V | tail -n 1)
javac -encoding utf-8 --release 11 -classpath "$JAR" -d build/apk/obj android/*.java build/apk/gen/Token.java
"$BT/d8" --min-api 30 --lib "$JAR" --output build/apk/dex build/apk/obj/dev/tel/bridge/*.class
"$BT/aapt2" link -I "$JAR" --manifest android/AndroidManifest.xml -o build/apk/base.apk
(cd build/apk/dex && zip -q ../base.apk classes.dex)
"$BT/zipalign" -f 4 build/apk/base.apk build/apk/aligned.apk
# The same key as tel.yml's, so that this bridge installs over the earlier one.
[ -f "$KEYSTORE" ] || keytool -genkeypair -keystore "$KEYSTORE" -storepass android \
  -keypass android -alias debug -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=iDroid tel"
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
  --out out/TelBridge-calls.apk build/apk/aligned.apk
