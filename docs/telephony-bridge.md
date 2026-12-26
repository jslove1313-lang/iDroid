# Host cellular call UI (experimental)

This is a private iDroid bridge, not an emulation of Apple's modem or the
CoreTelephony/CommCenter cellular API. The Android default-dialer role remains
required; Android Telecom owns the network call and audio.

## Incoming call path

- Android's `TelephonyInCallService` sends complete call snapshots through the
  existing private, same-UID battery socket. Caller handles are not written to
  the new transport's logs. Only an opted-in foreground iPhone guest is offered calls.
- The separately signed `idroid-callui` guest daemon reads `net.idroid.calls` and
  asks the real iOS CallKit framework to report an incoming call. It does not
  draw its own phone screen. The root daemon is the only executable allowed to
  read caller handles and submit `net.idroid.call.control` actions.
- A successful CallKit presentation is acknowledged to Android, then renewed
  while the daemon sees the call. The Android control activity remains the
  fallback if the guest never acknowledges within two seconds, the acknowledgment
  expires, the iDroid panel is left, or the guest rejects the call.
- Answer and end actions operate on the matching Android Telecom Call only.
  CallKit actions are fulfilled only after the observed Android state confirms
  the transition. Missing calls and stale commands cannot operate on other calls.
- The old signal/status-bar daemon is unchanged and separate from CallKit.

## Outgoing limitations

The existing `net.idroid.dial` interface still opens a dialer for confirmation.
There is not yet a verified caller of that interface from the built-in iOS
Phone app. AppleBaseband discovery/property-interest notifications alone are
not a modem or a voice-call implementation. Do not interpret random XPC
payloads or log text as a request to place a real call. Do not describe this
bridge as full iOS cellular telephony.

CallKit accepts incoming calls from apps; whether a launch daemon in this
particular iOS runtime is permitted to register a provider must be verified on
the target. The fallback intentionally stays active if registration fails.

## Single APK build

`APK Quick Build` has only an Ubuntu runner. LLVM 18's Clang and Mach-O LLD
compile and ad-hoc sign the new standalone arm64 iOS call UI executable using
independently declared public API interfaces and minimal TAPI import descriptions
(no Apple SDK, no Mac, no embedded Apple libraries). The iOS guest supplies
Foundation, CoreFoundation, CallKit, libobjc and libSystem at runtime.
The other guest binaries, including the existing SIM-status daemon, are
reused from the checksummed upstream beta. The fork kernel and Android app are
rebuilt on Linux. The workflow verifies the Mach-O architecture, platform,
runtime import names and SHA-256 ad-hoc signature page hashes before packaging,
then checks that the APK contains that exact executable. The existing APK
signing secret is unchanged.

Local Ubuntu reproduction: install `clang-18`, `lld-18`, Python 3; run
`scripts/build-call-ui-linux.sh`. The ordinary existing Mac build script
remains available to upstream developers, but is not used by Quick Build.
The standalone arm64 executable and its CallKit provider still need acceptance
testing in iDroid's specific arm64e firmware runtime.

## Device acceptance (non-emergency test number)

1. Install over the prior build, boot the same iPhone guest, and enable the
   existing mobile-signal setting. The user must have granted the Android
   dialer role to iDroid.
2. Keep the iOS panel visible and call the Galaxy from another phone. Check the
   real iOS native CallKit screen, answer, verify two-way audio, then end from
   iOS. Repeat ending from the remote end.
3. Leave iDroid or stop the guest and call again: real Android call controls
   must be available rather than silently missing the incoming call.
4. Dial from the built-in iOS Phone app to a non-emergency test number. This
   criterion is not implemented by the incoming-call bridge; it remains a
   separate CoreTelephony integration requirement.
