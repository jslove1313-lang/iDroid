// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import android.telecom.Call;
import android.telecom.InCallService;
import android.telecom.CallAudioState;

/** Telecom lifecycle adapter; requires the user-granted dialer role. */
public final class TelephonyInCallService extends InCallService {
    private static TelephonyInCallService active;

    @Override public void onCreate() {
        super.onCreate();
        active = this;
    }

    @Override public void onCallAdded(Call call) {
        super.onCallAdded(call);
        TelephonyCalls.add(call);
        android.content.Intent ui = new android.content.Intent(this, InCallActivity.class);
        ui.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP);
        try { startActivity(ui); } catch (RuntimeException e) {
            android.util.Log.w("iDroidTelephony", "Unable to open call controls", e);
        }
    }

    @Override public void onCallRemoved(Call call) {
        TelephonyCalls.remove(call);
        super.onCallRemoved(call);
    }

    @Override public void onDestroy() {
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
