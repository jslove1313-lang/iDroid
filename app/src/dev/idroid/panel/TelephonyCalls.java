// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import android.telecom.Call;
import android.content.Context;
import android.net.Uri;
import android.os.SystemClock;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import android.telecom.VideoProfile;
import android.os.Handler;
import android.os.Looper;
import java.util.LinkedHashMap;
import java.util.Map;

/** Main-thread call registry. Guest transport and dialer UI are separate layers. */
final class TelephonyCalls {
    private static final Map<Integer, Call> calls = new LinkedHashMap<>();
    private static final Map<Integer, Call.Callback> callbacks = new LinkedHashMap<>();
    // Random process epoch avoids accepting an old guest command after Android restarts.
    private static int nextId = new java.security.SecureRandom().nextInt(0x3fffffff) + 1;
    private static final Map<Integer, Long> presented = new LinkedHashMap<>();
    private static Context app;
    private static boolean guestForeground, fallback;
    private static final long LEASE_MS = 3500;
    private static final Handler main = new Handler(Looper.getMainLooper());

    static void attach(Context context) {
        app = context.getApplicationContext();
        publish();
    }

    static void setGuestForeground(Context context, boolean visible) {
        app = context.getApplicationContext();
        guestForeground = visible;
        if (!visible) presented.clear();
        publish();
    }

    static boolean guestAvailable() {
        return app != null && guestForeground && !fallback && CellularLink.optedIn(app);
    }

    static void fallbackShown() {
        fallback = true;
        presented.clear();
        publish();
    }

    static boolean guestPresentedAll() {
        if (!guestAvailable() || calls.size() > 4 || calls.isEmpty()) return false;
        long now = SystemClock.elapsedRealtime();
        for (int id : calls.keySet()) {
            Long when = presented.get(id);
            if (when == null || now - when > LEASE_MS) return false;
        }
        return true;
    }

    static void guestControl(int id, int action) {
        if (!guestAvailable() || !calls.containsKey(id)) return;
        if (action == 1) {
            if (!presented.containsKey(id))
                android.util.Log.i("iDroidTelephony", "Guest CallKit presentation acknowledged");
            presented.put(id, SystemClock.elapsedRealtime());
            return;
        }
        Long when = presented.get(id);
        if (when == null || SystemClock.elapsedRealtime() - when > LEASE_MS) return;
        boolean accepted = action == 2 ? control(id, "answer", '0')
                : action == 3 && control(id, "disconnect", '0');
        android.util.Log.i("iDroidTelephony", "Guest call action=" + action + " submitted=" + accepted);
    }

    private static int state(Call call) {
        switch (call.getState()) {
            case Call.STATE_RINGING: return 1;
            case Call.STATE_DIALING:
            case Call.STATE_CONNECTING: return 2;
            case Call.STATE_ACTIVE: return 3;
            case Call.STATE_HOLDING: return 4;
            case Call.STATE_DISCONNECTED: return 0;
            default: return 5;
        }
    }

    private static void publish() {
        if (app == null) return;
        // 'IDCS', offered, four {id,state,number[20]} entries; kernel/cellular.h.
        ByteBuffer b = ByteBuffer.allocate(120).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0x53434449);
        boolean offered = guestAvailable() && calls.size() <= 4;
        b.putInt(offered ? 1 : 0);
        if (offered) for (Map.Entry<Integer, Call> entry : calls.entrySet()) {
            Call call = entry.getValue();
            int state = state(call);
            if (state == 0) continue;
            b.putInt(entry.getKey()).putInt(state);
            byte[] handle = new byte[20];
            Call.Details details = call.getDetails();
            Uri uri = details == null ? null : details.getHandle();
            if (details != null && details.getHandlePresentation() == android.telecom.TelecomManager.PRESENTATION_ALLOWED
                    && uri != null && "tel".equalsIgnoreCase(uri.getScheme())) {
                String number = uri.getSchemeSpecificPart();
                if (number != null) {
                    number = number.replaceAll("[(). -]", "");
                    if (number.matches("[+]?[0-9]{1,15}")) {
                        byte[] ascii = number.getBytes(StandardCharsets.US_ASCII);
                        System.arraycopy(ascii, 0, handle, 0, ascii.length);
                    }
                }
            }
            b.put(handle);
        }
        BatteryLink.post(app, b.array());
    }

    static int add(Call call) {
        int id = nextId++;
        calls.put(id, call);
        Call.Callback callback = new Call.Callback() {
            @Override public void onStateChanged(Call c, int state) {
                android.util.Log.i("iDroidTelephony", "Call " + id + " state=" + state);
                publish();
            }
            @Override public void onDetailsChanged(Call c, Call.Details details) { publish(); }
        };
        callbacks.put(id, callback);
        call.registerCallback(callback, main);
        publish();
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
            presented.remove(found);
            if (calls.isEmpty()) fallback = false;
            publish();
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
