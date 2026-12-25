// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import android.telecom.Call;
import android.telecom.InCallService;
import android.telecom.CallAudioState;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

/** Telecom lifecycle adapter; requires the user-granted dialer role. */
public final class TelephonyInCallService extends InCallService {
    private static TelephonyInCallService active;
    private final Handler main = new Handler(Looper.getMainLooper());
    private long guestDeadline;
    private boolean fallbackOpened;
    private final Runnable checkPresentation = new Runnable() {
        @Override public void run() {
            if (TelephonyCalls.snapshot().isEmpty()) return;
            if (!fallbackOpened && (!TelephonyCalls.guestAvailable() ||
                    (SystemClock.elapsedRealtime() >= guestDeadline && !TelephonyCalls.guestPresentedAll()))) {
                android.content.Intent ui = new android.content.Intent(TelephonyInCallService.this, InCallActivity.class);
                ui.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP);
                try {
                    startActivity(ui);
                    fallbackOpened = true;
                    TelephonyCalls.fallbackShown();
                    android.util.Log.i("iDroidTelephony", "Guest UI unavailable; Android fallback");
                } catch (RuntimeException e) {
                    android.util.Log.w("iDroidTelephony", "Unable to open call controls", e);
                }
            }
            main.postDelayed(this, 500);
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        active = this;
        TelephonyCalls.attach(this);
    }

    @Override public void onCallAdded(Call call) {
        super.onCallAdded(call);
        TelephonyCalls.add(call);
        // The guest must actually acknowledge presentation. Never suppress the
        // Android call controls just because the host-to-guest socket is connected.
        guestDeadline = SystemClock.elapsedRealtime() + 2000;
        main.removeCallbacks(checkPresentation);
        main.post(checkPresentation);
    }

    @Override public void onCallRemoved(Call call) {
        TelephonyCalls.remove(call);
        if (TelephonyCalls.snapshot().isEmpty()) {
            fallbackOpened = false;
            main.removeCallbacks(checkPresentation);
        }
        super.onCallRemoved(call);
    }

    @Override public void onDestroy() {
        main.removeCallbacks(checkPresentation);
        for (Call call : getCalls()) TelephonyCalls.remove(call);
        if (active == this) active = null;
        super.onDestroy();
    }

    static boolean audio(boolean mute, boolean speaker) {
        if (active == null || android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) return false;
        try {
            active.setMuted(mute);
            active.setAudioRoute(speaker ? CallAudioState.ROUTE_SPEAKER : CallAudioState.ROUTE_WIRED_OR_EARPIECE);
            return true;
        } catch (RuntimeException e) { return false; }
    }
}
