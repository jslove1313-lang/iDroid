// SPDX-License-Identifier: GPL-3.0-or-later
package dev.tel.bridge;

import android.Manifest;
import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.provider.ContactsContract;
import android.telephony.SmsManager;
import android.telephony.SubscriptionManager;
import android.util.Log;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * The phone's SMS and MMS: history for the app, new ones as they arrive, and sending.
 * Chat messages (RCS) are kept by the messaging app itself and cannot be read by others.
 *
 * <pre>
 * MSG &lt;id&gt; &lt;in|out&gt; &lt;millis&gt; &lt;number&gt; &lt;name&gt; &lt;text&gt; &lt;new|old&gt;   (number, name, text in Base64)
 * MESSAGES-END | MESSAGES-ERROR &lt;why&gt; | SENT &lt;request&gt; | FAILED &lt;request&gt; &lt;why&gt;
 * </pre>
 */
@SuppressWarnings("deprecation")
final class Texts {
    private static final String TAG = "TelBridge";
    private static final String SENT = "dev.tel.bridge.SENT";

    private static final class Message {
        String id;
        boolean incoming;
        long time;
        String number;
        String text;
    }

    private static final class Sending {
        int left;
        boolean failed;
        Consumer<String> reply;
    }

    private final Context context;
    private final Consumer<String> push;
    private final HandlerThread thread = new HandlerThread("texts");
    private final Handler handler;
    // Ids already there or already pushed. The handler thread's alone.
    private final Set<String> seen = new HashSet<>();
    private final Map<String, Sending> sending = new HashMap<>();
    private final Set<String> requests = new HashSet<>();
    private ContentObserver observer;
    private BroadcastReceiver results;
    private int codes;

    Texts(Context context, Consumer<String> push) {
        this.context = context;
        this.push = push;
        thread.start();
        handler = new Handler(thread.getLooper());
    }

    /** Starts watching for new messages, once reading them has been allowed. */
    synchronized void watch() {
        if (observer != null || !allowed(Manifest.permission.READ_SMS)) return;
        Runnable look = new Runnable() {
            private boolean seeded;  // what was there before is not news
            private int failures;

            @Override
            public void run() {
                try {
                    for (Message m : recent(30, 15)) {
                        if (seen.add(m.id) && seeded) push.accept(line(m, new HashMap<>(), true));
                    }
                    seeded = true;
                } catch (RuntimeException e) {
                    // The permission can be allowed before the provider lets us in.
                    Log.e(TAG, "read messages failed", e);
                    if (!seeded && ++failures < 10) handler.postDelayed(this, 3000);
                }
            }
        };
        ContentObserver changes = new ContentObserver(handler) {
            @Override
            public void onChange(boolean self) {
                // Several changes come for one message, and an MMS gets its text a moment later.
                handler.removeCallbacks(look);
                handler.postDelayed(look, 800);
            }
        };
        try {
            context.getContentResolver().registerContentObserver(Uri.parse("content://mms-sms/"), true, changes);
        } catch (RuntimeException e) {
            Log.e(TAG, "cannot watch messages", e);
            return;
        }
        observer = changes;
        handler.post(look);
    }

    synchronized void close() {
        if (observer != null) context.getContentResolver().unregisterContentObserver(observer);
        if (results != null) context.unregisterReceiver(results);
        thread.quitSafely();
    }

    void history(Consumer<String> reply) {
        if (!allowed(Manifest.permission.READ_SMS)) {
            reply.accept("MESSAGES-ERROR " + pack("갤럭시의 브리지 앱에 SMS 권한이 없어요."));
            return;
        }
        watch();
        try {
            Map<String, String> names = new HashMap<>();
            for (Message m : recent(300, 100)) reply.accept(line(m, names, false));
            reply.accept("MESSAGES-END");
        } catch (RuntimeException e) {
            Log.e(TAG, "read messages failed", e);
            reply.accept("MESSAGES-ERROR " + pack("갤럭시에서 문자를 읽지 못했어요."));
        }
    }

    synchronized void send(String request, String number, String text, Consumer<String> reply) {
        if (!request.matches("[0-9A-Za-z-]{1,40}") || !requests.add(request)) return;
        String to = number.replaceAll("[ ()\\-.]", "");
        if (!allowed(Manifest.permission.SEND_SMS)) {
            reply.accept("FAILED " + request + " " + pack("갤럭시의 브리지 앱에 SMS 권한이 없어요."));
            return;
        }
        if (!to.matches("\\+?[0-9*#]{3,20}") || text.isEmpty() || text.length() > 2000) {
            reply.accept("FAILED " + request + " " + pack("번호나 내용을 확인해 주세요."));
            return;
        }
        listenForResults();
        try {
            SmsManager sms = SmsManager.getDefault();
            int sim = SubscriptionManager.getDefaultSmsSubscriptionId();
            if (sim != SubscriptionManager.INVALID_SUBSCRIPTION_ID) sms = SmsManager.getSmsManagerForSubscriptionId(sim);
            ArrayList<String> parts = sms.divideMessage(text);
            ArrayList<PendingIntent> intents = new ArrayList<>();
            Sending state = new Sending();
            state.left = parts.size();
            state.reply = reply;
            sending.put(request, state);
            for (int i = 0; i < parts.size(); i++) {
                Intent done = new Intent(SENT).setPackage(context.getPackageName()).putExtra("request", request);
                intents.add(PendingIntent.getBroadcast(context, ++codes, done,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
            }
            sms.sendMultipartTextMessage(to, null, parts, intents, null);
        } catch (RuntimeException e) {
            Log.e(TAG, "send failed", e);
            sending.remove(request);
            reply.accept("FAILED " + request + " " + pack("보내지 못했어요. 갤럭시의 기본 문자 SIM을 확인해 주세요."));
        }
    }

    private void listenForResults() {
        if (results != null) return;
        results = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent intent) {
                String request = intent.getStringExtra("request");
                synchronized (Texts.this) {
                    Sending state = sending.get(request);
                    if (state == null) return;
                    if (getResultCode() != Activity.RESULT_OK) state.failed = true;
                    if (--state.left > 0) return;
                    sending.remove(request);
                    state.reply.accept(state.failed
                            ? "FAILED " + request + " " + pack("통신사에서 보내지 못했어요.") : "SENT " + request);
                }
            }
        };
        IntentFilter filter = new IntentFilter(SENT);
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(results, filter, Context.RECEIVER_NOT_EXPORTED);
        else context.registerReceiver(results, filter);
    }

    /** The newest SMS and MMS together, oldest first. */
    private List<Message> recent(int sms, int mms) {
        List<Message> out = new ArrayList<>();
        ContentResolver resolver = context.getContentResolver();
        try (Cursor c = resolver.query(Uri.parse("content://sms"),
                new String[] {"_id", "address", "date", "type", "body"}, "type IN (1,2)", null, "date DESC")) {
            while (c != null && out.size() < sms && c.moveToNext()) {
                Message m = new Message();
                m.id = "s" + c.getLong(0);
                m.number = c.getString(1);
                m.time = c.getLong(2);
                m.incoming = c.getInt(3) == 1;
                m.text = c.getString(4);
                out.add(m);
            }
        }
        int plain = out.size();
        // m_type 132 is a received message, 128 a sent one; others are notices about messages.
        try (Cursor c = resolver.query(Uri.parse("content://mms"), new String[] {"_id", "date", "msg_box"},
                "msg_box IN (1,2) AND m_type IN (128,132)", null, "date DESC")) {
            while (c != null && out.size() - plain < mms && c.moveToNext()) {
                Message m = new Message();
                long id = c.getLong(0);
                m.id = "m" + id;
                m.time = c.getLong(1) * 1000;
                m.incoming = c.getInt(2) == 1;
                m.number = mmsNumber(id, m.incoming);
                m.text = mmsText(id);
                out.add(m);
            }
        } catch (RuntimeException e) {
            Log.e(TAG, "read MMS failed", e);
        }
        Collections.sort(out, (a, b) -> Long.compare(a.time, b.time));
        return out;
    }

    private String mmsNumber(long id, boolean incoming) {
        // 137 is the sender, 151 a recipient.
        try (Cursor c = context.getContentResolver().query(Uri.parse("content://mms/" + id + "/addr"),
                new String[] {"address"}, "type=" + (incoming ? 137 : 151), null, null)) {
            while (c != null && c.moveToNext()) {
                String address = c.getString(0);
                if (address != null && !address.equals("insert-address-token")) return address;
            }
        }
        return null;
    }

    private String mmsText(long id) {
        StringBuilder text = new StringBuilder();
        boolean attachment = false;
        try (Cursor c = context.getContentResolver().query(Uri.parse("content://mms/part"),
                new String[] {"_id", "ct", "text", "_data"}, "mid=" + id, null, null)) {
            while (c != null && c.moveToNext()) {
                String type = c.getString(1);
                if ("text/plain".equals(type)) {
                    String part = c.getString(3) != null ? read("content://mms/part/" + c.getLong(0)) : c.getString(2);
                    if (part != null) text.append(text.length() > 0 ? "\n" : "").append(part);
                } else if (type != null && !type.equals("application/smil")) {
                    attachment = true;
                }
            }
        }
        if (attachment) text.append(text.length() > 0 ? "\n" : "").append("[첨부 파일: 갤럭시에서 확인]");
        return text.toString();
    }

    private String read(String uri) {
        try (InputStream in = context.getContentResolver().openInputStream(Uri.parse(uri))) {
            byte[] buffer = new byte[16_000];
            int length = 0;
            int n;
            while (length < buffer.length && (n = in.read(buffer, length, buffer.length - length)) > 0) length += n;
            return new String(buffer, 0, length, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    private String line(Message m, Map<String, String> names, boolean isNew) {
        String number = m.number == null ? "" : m.number;
        String name = names.computeIfAbsent(number, this::name);
        String text = m.text == null ? "" : m.text;
        if (text.length() > 4000) text = text.substring(0, 4000);
        return "MSG " + m.id + " " + (m.incoming ? "in" : "out") + " " + m.time + " " + pack(number) + " "
                + pack(name) + " " + pack(text) + " " + (isNew ? "new" : "old");
    }

    private String name(String number) {
        if (number.isEmpty() || !allowed(Manifest.permission.READ_CONTACTS)) return "";
        Uri uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number));
        try (Cursor c = context.getContentResolver().query(uri,
                new String[] {ContactsContract.PhoneLookup.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToNext() && c.getString(0) != null) return c.getString(0);
        } catch (RuntimeException e) {
            Log.e(TAG, "name lookup failed", e);
        }
        return "";
    }

    private boolean allowed(String permission) {
        return context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    /** Base64, or "-" for nothing, so that a field is never empty. */
    static String pack(String s) {
        return s.isEmpty() ? "-" : Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    static String unpack(String s) {
        return s.equals("-") ? "" : new String(Base64.getDecoder().decode(s), StandardCharsets.UTF_8);
    }
}
