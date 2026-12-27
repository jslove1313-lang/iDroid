// SPDX-License-Identifier: GPL-3.0-or-later
package dev.tel.bridge;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Line protocol with the iOS app over loopback. It uses no Android classes, so that it can be
 * run and tested on a computer.
 *
 * <pre>
 * pairing   app: PAIR &lt;code on the Android screen&gt;          bridge: KEY &lt;key&gt; | DENIED
 * session   app: HELLO &lt;app nonce&gt;
 *           bridge: HELLO &lt;bridge nonce&gt; &lt;HMAC(key, "bridge app-nonce bridge-nonce")&gt; | DENIED
 *           app: AUTH &lt;HMAC(key, "app bridge-nonce app-nonce")&gt;   bridge: OK | DENIED
 * then      app: ANSWER &lt;id&gt; | HANGUP &lt;id&gt; | MESSAGES | CONTACTS | SEND &lt;request&gt; &lt;to&gt; &lt;text&gt;
 *           bridge: RING &lt;id&gt; &lt;number or -&gt; | OUT &lt;id&gt; &lt;number&gt; | ACTIVE &lt;id&gt; | END &lt;id&gt;
 *                   | IDLE | PING | what {@link Data} replies and pushes
 * </pre>
 *
 * The key never goes over the connection after pairing, and each side proves it has it: an app
 * that listened on the port in the bridge's place learns nothing it could use to read messages.
 */
final class CallServer {
    interface Phone {
        void answer();
        void hangUp();
    }

    interface Keys {
        /** The key the app was given, or null. */
        String current();
        /** A new key if this is the code the user was shown just now, else null. */
        String pair(String code);
    }

    interface Data {
        /** MESSAGES, CONTACTS or SEND from the app. Runs on the connection's own thread. */
        void request(String[] words, Consumer<String> reply);
    }

    private final ServerSocket server = new ServerSocket();
    private final Keys keys;
    private final Phone phone;
    private final Data data;
    private final SecureRandom random = new SecureRandom();
    // One thread does every write: the caller may be Android's main thread, which may not.
    private final ScheduledExecutorService writer = Executors.newSingleThreadScheduledExecutor();
    private Socket client;          // the writer thread's alone
    private String id;              // null: no call to show
    private String number = "-";
    private boolean active;
    private boolean outgoing;       // dialed from iOS

    CallServer(int port, Keys keys, Phone phone, Data data) throws IOException {
        this.keys = keys;
        this.phone = phone;
        this.data = data;
        server.setReuseAddress(true);
        server.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), port));
    }

    void start() {
        new Thread(this::accept, "call-accept").start();
        writer.scheduleWithFixedDelay(() -> write("PING"), 20, 20, TimeUnit.SECONDS);
    }

    void close() {
        try {
            server.close();
        } catch (IOException ignored) {
        }
        writer.execute(() -> drop(client));
        writer.shutdown();
    }

    /** An incoming call is ringing; number is "-" while unknown. */
    synchronized void ringing(String caller) {
        if (id == null) {
            id = UUID.randomUUID().toString();
            number = caller;
            active = false;
        } else if (active || !number.equals("-") || caller.equals("-")) {
            return;
        } else {
            number = caller;
        }
        push("RING " + id + " " + number);
    }

    /** A call dialed from iOS has started on the phone. */
    synchronized void outgoing(String callee) {
        if (id != null) return;
        id = UUID.randomUUID().toString();
        number = callee;
        active = true;
        outgoing = true;
        push("OUT " + id + " " + number);
    }

    synchronized void answered() {
        if (id == null || active) return;
        active = true;
        push("ACTIVE " + id);
    }

    synchronized void idle() {
        if (id == null) return;
        push("END " + id);
        id = null;
        number = "-";
        active = false;
        outgoing = false;
    }

    /** Tells the connected app, if there is one. */
    void push(String line) {
        later(() -> write(line));
    }

    private void later(Runnable task) {
        try {
            writer.execute(task);
        } catch (RejectedExecutionException closed) {
        }
    }

    private void write(String line) {
        if (client == null) return;
        try {
            send(client, line);
        } catch (IOException e) {
            drop(client);
        }
    }

    private static void send(Socket socket, String line) throws IOException {
        OutputStream out = socket.getOutputStream();
        out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    private void drop(Socket socket) {
        if (socket == null) return;
        try {
            socket.close();
        } catch (IOException ignored) {
        }
        if (socket == client) client = null;
    }

    private void accept() {
        while (!server.isClosed()) {
            try {
                Socket socket = server.accept();
                new Thread(() -> serve(socket), "call-client").start();
            } catch (IOException e) {
                if (server.isClosed()) return;
            }
        }
    }

    private void serve(Socket socket) {
        try (socket) {
            socket.setSoTimeout(5000);
            InputStream in = new BufferedInputStream(socket.getInputStream());
            if (!admit(socket, in)) return;
            socket.setSoTimeout(0);
            attach(socket);
            String line;
            while ((line = readLine(in, 20_000)) != null) command(socket, line);
        } catch (IOException ignored) {
        }
    }

    private boolean admit(Socket socket, InputStream in) throws IOException {
        String first = readLine(in, 200);
        if (first == null) return false;
        String[] words = first.split(" ");
        if (words.length == 2 && words[0].equals("PAIR")) {
            String key = keys.pair(words[1]);
            send(socket, key == null ? "DENIED" : "KEY " + key);
            return false;  // the app comes back with HELLO
        }
        String key = keys.current();
        if (key == null || words.length != 2 || !words[0].equals("HELLO") || !words[1].matches("[0-9a-f]{32}")) {
            send(socket, "DENIED");
            return false;
        }
        byte[] fresh = new byte[16];
        random.nextBytes(fresh);
        String nonce = hex(fresh);
        send(socket, "HELLO " + nonce + " " + hmac(key, "bridge " + words[1] + " " + nonce));
        String answer = readLine(in, 200);
        String expected = "AUTH " + hmac(key, "app " + nonce + " " + words[1]);
        if (answer == null || !MessageDigest.isEqual(answer.getBytes(StandardCharsets.UTF_8),
                expected.getBytes(StandardCharsets.UTF_8))) {
            send(socket, "DENIED");
            return false;
        }
        send(socket, "OK");
        return true;
    }

    static String hmac(String key, String text) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return hex(mac.doFinal(text.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder();
        for (byte b : bytes) out.append(Character.forDigit((b >> 4) & 15, 16)).append(Character.forDigit(b & 15, 16));
        return out.toString();
    }

    /** The newest client takes over and is told how things stand. */
    private synchronized void attach(Socket socket) {
        String ring = id == null ? null : (outgoing ? "OUT " : "RING ") + id + " " + number;
        String then = id != null && active && !outgoing ? "ACTIVE " + id : null;
        later(() -> {
            drop(client);
            client = socket;
            if (ring == null) write("IDLE");
            else write(ring);
            if (then != null) write(then);
        });
    }

    private void command(Socket from, String line) {
        String[] words = line.split(" ");
        switch (words[0]) {
            case "ANSWER":
            case "HANGUP":
                synchronized (this) {
                    if (id == null) return;
                    if (line.equals("ANSWER " + id) && !active) phone.answer();
                    else if (line.equals("HANGUP " + id)) phone.hangUp();
                }
                break;
            case "MESSAGES":
            case "CONTACTS":
            case "SEND":
                // The answer is for whoever asked, not for a client that has since taken over.
                data.request(words, reply -> later(() -> {
                    if (client == from) write(reply);
                }));
                break;
            default:
                break;
        }
    }

    private static String readLine(InputStream in, int limit) throws IOException {
        StringBuilder line = new StringBuilder();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') return line.toString();
            if (line.length() >= limit) return null;
            line.append((char) c);
        }
        return null;
    }
}
