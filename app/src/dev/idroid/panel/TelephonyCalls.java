// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import android.telecom.Call;
import android.telecom.VideoProfile;
import android.os.Handler;
import android.os.Looper;
import java.util.LinkedHashMap;
import java.util.Map;

/** Main-thread call registry. Guest transport and dialer UI are separate layers. */
final class TelephonyCalls {
    private static final Map<Integer, Call> calls = new LinkedHashMap<>();
    private static final Map<Integer, Call.Callback> callbacks = new LinkedHashMap<>();
    private static int nextId = 1;
    private static final Handler main = new Handler(Looper.getMainLooper());

    static int add(Call call) {
        int id = nextId++;
        calls.put(id, call);
        Call.Callback callback = new Call.Callback() {
            @Override public void onStateChanged(Call c, int state) {
                android.util.Log.i("iDroidTelephony", "Call " + id + " state=" + state);
            }
        };
        callbacks.put(id, callback);
        call.registerCallback(callback, main);
        return id;
    }

    static void remove(Call call) {
        Integer found = null;
        for (Map.Entry<Integer, Call> entry : calls.entrySet()) {
            if (entry.getValue() == call) { found = entry.getKey(); break; }
        }
        if (found != null) {
            Call.Callback callback = callbacks.remove(found);
            if (callback != null) call.unregisterCallback(callback);
            calls.remove(found);
        }
    }

    static boolean control(int id, String action, char digit) {
        if (Looper.myLooper() != Looper.getMainLooper()) return false;
        Call call = calls.get(id);
        if (call == null) return false;
        try {
            switch (action) {
                case "answer":
                    if (call.getState() != Call.STATE_RINGING) return false;
                    call.answer(VideoProfile.STATE_AUDIO_ONLY); break;
                case "disconnect": call.disconnect(); break;
                case "hold":
                    if (!call.getDetails().can(Call.Details.CAPABILITY_HOLD)) return false;
                    call.hold(); break;
                case "unhold":
                    if (call.getState() != Call.STATE_HOLDING) return false;
                    call.unhold(); break;
                case "dtmf":
                    if ("0123456789*#".indexOf(digit) < 0 || call.getState() != Call.STATE_ACTIVE) return false;
                    call.playDtmfTone(digit);
                    main.postDelayed(call::stopDtmfTone, 150); break;
                default: return false;
            }
            return true;
        } catch (RuntimeException e) { return false; }
    }

    static Map<Integer, Call> snapshot() {
        return new LinkedHashMap<>(calls);
    }

    private TelephonyCalls() {}
}
