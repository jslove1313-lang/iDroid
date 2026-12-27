// SPDX-License-Identifier: GPL-3.0-or-later
package dev.tel.bridge;

import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.PowerManager;
import android.telecom.Call;
import android.telecom.CallAudioState;
import android.telecom.InCallService;
import android.telecom.PhoneAccountHandle;
import android.telecom.TelecomManager;
import android.util.Log;
import java.util.List;

/**
 * The call screen's side of Android, used only while this app is the default phone app. Android
 * then shows no call screen of its own (except for emergency calls): this service has to offer
 * answering and hanging up itself. A call dialed from iOS gets only a notification, so that iOS
 * stays in front; any other gets {@link CallScreen}.
 */
@SuppressWarnings("deprecation")
public class InCall extends InCallService {
    private static final String TAG = "TelBridge";
    private static final int ID = 2;
    static InCall instance;
    private PowerManager.WakeLock proximity;
    private boolean wasRinging;

    private final Call.Callback changes = new Call.Callback() {
        @Override
        public void onStateChanged(Call call, int state) {
            if (state == Call.STATE_SELECT_PHONE_ACCOUNT) chooseSim(call);
            update();
        }

        @Override
        public void onDetailsChanged(Call call, Call.Details details) {
            update();
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        NotificationManager nm = getSystemService(NotificationManager.class);
        // Android plays the ringtone; these only show.
        NotificationChannel ring = new NotificationChannel("ring", "걸려 온 전화", NotificationManager.IMPORTANCE_HIGH);
        ring.setSound(null, null);
        nm.createNotificationChannel(ring);
        nm.createNotificationChannel(new NotificationChannel("call", "통화 중", NotificationManager.IMPORTANCE_LOW));
        PowerManager power = getSystemService(PowerManager.class);
        if (power.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) {
            proximity = power.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "TelBridge:ear");
            proximity.setReferenceCounted(false);
        }
    }

    @Override
    public void onDestroy() {
        release();
        getSystemService(NotificationManager.class).cancel(ID);
        instance = null;
        super.onDestroy();
    }

    @Override
    public void onCallAdded(Call call) {
        call.registerCallback(changes);
        int state = call.getState();
        boolean dialing = state == Call.STATE_DIALING || state == Call.STATE_CONNECTING
                || state == Call.STATE_SELECT_PHONE_ACCOUNT;
        if (state == Call.STATE_SELECT_PHONE_ACCOUNT) chooseSim(call);
        if (dialing && !Bridge.dialedFromIos(number(call))) show();
        update();
    }

    @Override
    public void onCallRemoved(Call call) {
        call.unregisterCallback(changes);
        update();
    }

    @Override
    public void onCallAudioStateChanged(CallAudioState state) {
        update();
    }

    /** With two SIMs and none chosen as the default, a call waits for one to be picked. */
    private void chooseSim(Call call) {
        try {
            TelecomManager telecom = getSystemService(TelecomManager.class);
            PhoneAccountHandle sim = telecom.getUserSelectedOutgoingPhoneAccount();
            if (sim == null) {
                List<PhoneAccountHandle> all = telecom.getCallCapablePhoneAccounts();
                if (!all.isEmpty()) sim = all.get(0);
            }
            if (sim != null) call.phoneAccountSelected(sim, false);
            else call.disconnect();
        } catch (SecurityException e) {
            Log.e(TAG, "cannot choose a SIM", e);
            call.disconnect();
        }
    }

    /** The call the buttons are about: a ringing one first, then the one being talked on. */
    Call current() {
        Call best = null;
        for (Call call : getCalls()) {
            if (call.getParent() != null) continue;  // shown as its conference
            if (best == null || rank(call) > rank(best)) best = call;
        }
        return best;
    }

    private static int rank(Call call) {
        switch (call.getState()) {
            case Call.STATE_RINGING: return 4;
            case Call.STATE_ACTIVE:
            case Call.STATE_DIALING:
            case Call.STATE_CONNECTING:
            case Call.STATE_SELECT_PHONE_ACCOUNT: return 3;
            case Call.STATE_HOLDING: return 2;
            default: return 1;
        }
    }

    static String number(Call call) {
        Uri handle = call.getDetails().getHandle();
        return handle == null ? "" : handle.getSchemeSpecificPart();
    }

    static String title(Call call) {
        Call.Details details = call.getDetails();
        String name = details.getContactDisplayName();
        if (name == null || name.isEmpty()) name = details.getCallerDisplayName();
        if (name != null && !name.isEmpty()) return name;
        String number = number(call);
        return number.isEmpty() ? "번호 없음" : number;
    }

    static String status(Call call) {
        switch (call.getState()) {
            case Call.STATE_RINGING: return "걸려 온 전화";
            case Call.STATE_ACTIVE: return "통화 중";
            case Call.STATE_HOLDING: return "보류 중";
            case Call.STATE_DIALING:
            case Call.STATE_CONNECTING:
            case Call.STATE_SELECT_PHONE_ACCOUNT: return "거는 중";
            default: return "통화 종료";
        }
    }

    void answer() {
        Call call = current();
        if (call != null && call.getState() == Call.STATE_RINGING) call.answer(0 /* audio only */);
    }

    void hangUp() {
        Call call = current();
        if (call == null) return;
        if (call.getState() == Call.STATE_RINGING) call.reject(false, null);
        else call.disconnect();
    }

    boolean speakerOn() {
        CallAudioState audio = getCallAudioState();
        return audio != null && audio.getRoute() == CallAudioState.ROUTE_SPEAKER;
    }

    boolean muted() {
        CallAudioState audio = getCallAudioState();
        return audio != null && audio.isMuted();
    }

    void toggleSpeaker() {
        setAudioRoute(speakerOn() ? CallAudioState.ROUTE_WIRED_OR_EARPIECE : CallAudioState.ROUTE_SPEAKER);
    }

    void toggleMute() {
        setMuted(!muted());
    }

    private void show() {
        try {
            startActivity(new Intent(this, CallScreen.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException e) {
            Log.e(TAG, "show call screen failed", e);
        }
    }

    private void update() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        Call call = current();
        if (call == null || call.getState() == Call.STATE_DISCONNECTED) {
            wasRinging = false;
            nm.cancel(ID);
            release();
            CallScreen.refresh();
            return;
        }
        boolean ringing = call.getState() == Call.STATE_RINGING;
        // From ringing to talking the notification changes channel: take the old one down first.
        if (wasRinging != ringing) nm.cancel(ID);
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, CallScreen.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder n = new Notification.Builder(this, ringing ? "ring" : "call")
                .setSmallIcon(android.R.drawable.sym_action_call)
                .setContentTitle(title(call))
                .setContentText(status(call))
                .setCategory(Notification.CATEGORY_CALL)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(open);
        if (ringing) {
            n.setFullScreenIntent(open, true);
            n.addAction(action("받기", CallButtons.ANSWER));
            n.addAction(action("거절", CallButtons.HANG_UP));
        } else {
            n.addAction(action("끊기", CallButtons.HANG_UP));
            n.addAction(action(speakerOn() ? "스피커 끄기" : "스피커", CallButtons.SPEAKER));
        }
        nm.notify(ID, n.build());
        // Nothing may be left unanswerable: without notifications, or on a locked phone, open
        // the screen itself.
        if (ringing && !wasRinging && (!nm.areNotificationsEnabled()
                || getSystemService(KeyguardManager.class).isKeyguardLocked())) {
            show();
        }
        wasRinging = ringing;
        boolean atEar = (call.getState() == Call.STATE_ACTIVE || call.getState() == Call.STATE_DIALING)
                && !speakerOn();
        if (atEar && proximity != null && !proximity.isHeld()) proximity.acquire(4 * 60 * 60 * 1000L);
        else if (!atEar) release();
        CallScreen.refresh();
    }

    private Notification.Action action(String label, String what) {
        Intent intent = new Intent(this, CallButtons.class).setAction(what);
        PendingIntent send = PendingIntent.getBroadcast(this, what.hashCode(), intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Action.Builder(null, label, send).build();
    }

    private void release() {
        if (proximity != null && proximity.isHeld()) {
            proximity.release(PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY);
        }
    }
}
