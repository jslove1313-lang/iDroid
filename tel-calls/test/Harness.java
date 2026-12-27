// SPDX-License-Identifier: GPL-3.0-or-later
package dev.tel.bridge;
import java.io.*;
public class Harness {
    static volatile boolean pairing;
    static volatile String key;
    static volatile CallServer server;
    public static void main(String[] args) throws Exception {
        CallServer s = new CallServer(8767, new CallServer.Keys() {
            public String current() { return key; }
            public synchronized String pair(String code) {
                if (!pairing || !code.equals("123456")) return null;
                pairing = false;
                key = java.util.UUID.randomUUID().toString().replace("-", "");
                return key;
            }
        }, new CallServer.Phone() {
            public void answer() { System.out.println("PHONE answer"); System.out.flush(); }
            public void hangUp() { System.out.println("PHONE hangup"); System.out.flush(); }
        }, (words, reply) -> {
            if (words[0].equals("MESSAGES")) { reply.accept("MSG s1 in 0 - - aGk= old"); reply.accept("MESSAGES-END"); }
            else if (words[0].equals("CONTACTS")) reply.accept("CONTACTS-END 0");
            else if (words[0].equals("SEND")) reply.accept("SENT " + words[1] + " " + words[2].length() + " " + words[3].length());
        });
        s.start();
        System.out.println("READY"); System.out.flush();
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in));
        String l;
        while ((l = in.readLine()) != null) {
            if (l.startsWith("ringing ")) s.ringing(l.substring(8));
            else if (l.startsWith("out ")) s.outgoing(l.substring(4));
            else if (l.equals("answered")) s.answered();
            else if (l.equals("idle")) s.idle();
            else if (l.startsWith("push ")) s.push(l.substring(5));
            else if (l.equals("button")) { pairing = true; System.out.println("OK"); System.out.flush(); }
            else if (l.equals("quit")) break;
        }
        s.close();
        System.exit(0);
    }
}
