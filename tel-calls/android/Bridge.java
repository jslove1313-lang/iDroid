// SPDX-License-Identifier: GPL-3.0-or-later
package dev.tel.bridge;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.telecom.TelecomManager;
import android.telephony.TelephonyManager;
import android.util.Log;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;

@SuppressWarnings("deprecation")
public class Bridge extends Service implements CallServer.Phone, CallServer.Keys {
    private static final String TAG = "TelBridge";
    private static final String IDROID = "dev.idroid.panel";
    // Set by the button in Main: until then one app may ask for a key.
    static volatile long pairingUntil;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Thread dialWorker;
    private long last;
    private String lastId = "";
    private CallServer calls;
    private boolean watching;
    private boolean offhook;
    private boolean ringPending;
    // The number iOS asked for, until the phone starts that call.
    private volatile String dialing;
    private volatile long dialedAt;
    private final Runnable ringWithoutNumber = () -> {
        ringPending = false;
        calls.ringing("-");
    };

    private final BroadcastReceiver phoneState = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String state = intent.getStringExtra(TelephonyManager.EXTRA_STATE);
            if (TelephonyManager.EXTRA_STATE_RINGING.equals(state)) {
                // A second call during a call stays with Android: ending it from iOS could
                // end the call that is already going on.
                if (offhook) return;
                dialing = null;
                String number = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER);
                number = number == null ? "" : number.replaceAll("[^+0-9]", "");
                if (!number.isEmpty()) {
                    cancelPending();
                    calls.ringing(number);
                } else if (!ringPending) {
                    // The broadcast comes twice, with and without the number.
                    ringPending = true;
                    main.postDelayed(ringWithoutNumber, 800);
                }
            } else if (TelephonyManager.EXTRA_STATE_OFFHOOK.equals(state)) {
                offhook = true;
                cancelPending();
                String dialed = dialing;
                dialing = null;
                if (dialed != null && SystemClock.elapsedRealtime() - dialedAt < 30_000) {
                    calls.outgoing(dialed);
                    showIos();
                } else {
                    calls.answered();
                }
            } else if (TelephonyManager.EXTRA_STATE_IDLE.equals(state)) {
                offhook = false;
                dialing = null;
                cancelPending();
                calls.idle();
            }
        }
    };

    private void cancelPending() {
        ringPending = false;
        main.removeCallbacks(ringWithoutNumber);
    }

    /**
     * Android's call screen comes up over iOS. Bring iDroid back in front of it; the call goes on
     * behind. Starting an activity from a service needs "display over other apps".
     */
    private void showIos() {
        if (!Settings.canDrawOverlays(this)) return;
        Intent ios = getPackageManager().getLaunchIntentForPackage(IDROID);
        if (ios == null) return;
        Runnable show = () -> {
            try {
                startActivity(ios);
            } catch (RuntimeException e) {
                Log.e(TAG, "show iOS failed", e);
            }
        };
        // Twice: the call screen may take a moment to appear.
        main.postDelayed(show, 700);
        main.postDelayed(show, 2000);
    }

    @Override
    public void answer() {
        try {
            getSystemService(TelecomManager.class).acceptRingingCall();
            showIos();
        } catch (RuntimeException e) {
            Log.e(TAG, "answer failed", e);
        }
    }

    @Override
    public void hangUp() {
        try {
            getSystemService(TelecomManager.class).endCall();
        } catch (RuntimeException e) {
            Log.e(TAG, "hang up failed", e);
        }
    }

    @Override
    public String current() {
        return getSharedPreferences("calls", MODE_PRIVATE).getString("key", null);
    }

    @Override
    public synchronized String pair() {
        if (SystemClock.elapsedRealtime() >= pairingUntil) return null;
        pairingUntil = 0;
        String key = UUID.randomUUID().toString().replace("-", "");
        getSharedPreferences("calls", MODE_PRIVATE).edit().putString("key", key).apply();
        return key;
    }

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("b", "Bridge", NotificationManager.IMPORTANCE_LOW));
        startForeground(1, new Notification.Builder(this, "b")
                .setSmallIcon(android.R.drawable.sym_action_call)
                .setContentTitle("iOS 전화 브리지 실행 중").build());
        if (dialWorker == null || !dialWorker.isAlive()) {
            dialWorker = new Thread(this::listenForDial);
            dialWorker.start();
        }
        if (calls == null) {
            try {
                calls = new CallServer(8767, this, this);
                calls.start();
            } catch (IOException e) {
                Log.e(TAG, "call server failed", e);
            }
        }
        if (calls != null && !watching) {
            IntentFilter filter = new IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED);
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(phoneState, filter, Context.RECEIVER_EXPORTED);
            else registerReceiver(phoneState, filter);
            watching = true;
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        if (watching) unregisterReceiver(phoneState);
        if (calls != null) calls.close();
        super.onDestroy();
    }

    private void listenForDial() {
        try (DatagramSocket s = new DatagramSocket(8766, InetAddress.getByName("127.0.0.1"))) {
            byte[] buf = new byte[256];
            while (true) {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                s.receive(p);
                dial(new String(buf, 0, p.getLength(), StandardCharsets.US_ASCII));
            }
        } catch (Exception e) {
            Log.e(TAG, "listen failed", e);
        }
    }

    // "<token> <call uuid> <number>"
    private void dial(String message) {
        String[] f = message.split(" ");
        if (f.length != 3 || !MessageDigest.isEqual(f[0].getBytes(), Token.VALUE.getBytes())) return;
        String number = f[2];
        if (!number.matches("\\+?[0-9]{7,15}") || f[1].equals(lastId)) return;
        long now = SystemClock.elapsedRealtime();
        if (last != 0 && now - last < 5000) return;
        try {
            if (getSystemService(TelephonyManager.class).isEmergencyNumber(number)) return;
            lastId = f[1];
            last = now;
            dialedAt = now;
            dialing = number;
            getSystemService(TelecomManager.class).placeCall(Uri.fromParts("tel", number, null), null);
        } catch (RuntimeException e) {
            Log.e(TAG, "call failed", e);
        }
    }
}
