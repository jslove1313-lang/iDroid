// SPDX-License-Identifier: GPL-3.0-or-later
package dev.tel.bridge;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Line protocol with the iOS call app over loopback. It uses no Android classes, so that it
 * can be run and tested on a computer.
 *
 * app:    PAIR | HELLO <key> | ANSWER <id> | HANGUP <id>
 * bridge: KEY <key> | DENIED | RING <id> <number or -> | OUT <id> <number> | ACTIVE <id>
 *         | END <id> | IDLE | PING
 */
final class CallServer {
    interface Phone {
        void answer();
        void hangUp();
    }

    interface Keys {
        /** The key the app was given, or null. */
        String current();
        /** A new key while the user has asked to connect an app, else null. */
        String pair();
    }

    private final ServerSocket server = new ServerSocket();
    private final Keys keys;
    private final Phone phone;
    // One thread does every write: the caller may be Android's main thread, which may not.
    private final ScheduledExecutorService writer = Executors.newSingleThreadScheduledExecutor();
    private Socket client;          // the writer thread's alone
    private String id;              // null: no call to show
    private String number = "-";
    private boolean active;
    private boolean outgoing;       // dialed from iOS

    CallServer(int port, Keys keys, Phone phone) throws IOException {
        this.keys = keys;
        this.phone = phone;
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
        send("RING " + id + " " + number);
    }

    /** A call dialed from iOS has started on the phone. */
    synchronized void outgoing(String callee) {
        if (id != null) return;
        id = UUID.randomUUID().toString();
        number = callee;
        active = true;
        outgoing = true;
        send("OUT " + id + " " + number);
    }

    synchronized void answered() {
        if (id == null || active) return;
        active = true;
        send("ACTIVE " + id);
    }

    synchronized void idle() {
        if (id == null) return;
        send("END " + id);
        id = null;
        number = "-";
        active = false;
        outgoing = false;
    }

    private void send(String line) {
        writer.execute(() -> write(line));
    }

    private void write(String line) {
        if (client == null) return;
        try {
            OutputStream out = client.getOutputStream();
            out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
        } catch (IOException e) {
            drop(client);
        }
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
            InputStream in = socket.getInputStream();
            String first = readLine(in);
            if (first == null || !admit(socket, first)) return;
            socket.setSoTimeout(0);
            attach(socket);
            String line;
            while ((line = readLine(in)) != null) command(line);
        } catch (IOException ignored) {
        }
    }

    private boolean admit(Socket socket, String first) throws IOException {
        String answer = null;
        if (first.equals("PAIR")) {
            String key = keys.pair();
            if (key != null) answer = "KEY " + key;
        } else {
            String key = keys.current();
            if (key != null && MessageDigest.isEqual(first.getBytes(StandardCharsets.UTF_8),
                    ("HELLO " + key).getBytes(StandardCharsets.UTF_8))) return true;
        }
        OutputStream out = socket.getOutputStream();
        out.write(((answer == null ? "DENIED" : answer) + "\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
        return answer != null;
    }

    /** The newest client takes over and is told how things stand. */
    private synchronized void attach(Socket socket) {
        String ring = id == null ? null : (outgoing ? "OUT " : "RING ") + id + " " + number;
        String then = id != null && active && !outgoing ? "ACTIVE " + id : null;
        writer.execute(() -> {
            drop(client);
            client = socket;
            if (ring == null) write("IDLE");
            else write(ring);
            if (then != null) write(then);
        });
    }

    private synchronized void command(String line) {
        if (id == null) return;
        if (line.equals("ANSWER " + id) && !active) phone.answer();
        else if (line.equals("HANGUP " + id)) phone.hangUp();
    }

    private static String readLine(InputStream in) throws IOException {
        StringBuilder line = new StringBuilder();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') return line.toString();
            if (line.length() >= 200) return null;
            line.append((char) c);
        }
        return null;
    }
}
