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

`APK Quick Build` uses a standard GitHub-hosted Mac to build the new call UI
guest executable, reuses the existing cellular and other upstream beta components on Linux, and
rebuilds the fork kernel and Android app. It refuses to publish an APK if the
newly built call UI guest executable is not the one in the APK. The existing
APK signing secret is unchanged. If GitHub cannot allocate the standard Mac
runner, the build cannot complete; reusing the old cellular executable would
not implement this feature.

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
