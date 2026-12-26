// SPDX-License-Identifier: GPL-3.0-or-later
package dev.tel.bridge;
import java.io.*;
public class Harness {
    static volatile boolean pairing;
    static volatile String key;
    public static void main(String[] args) throws Exception {
        CallServer s = new CallServer(8767, new CallServer.Keys() {
            public String current() { return key; }
            public synchronized String pair() {
                if (!pairing) return null;
                pairing = false;
                key = java.util.UUID.randomUUID().toString().replace("-", "");
                return key;
            }
        }, new CallServer.Phone() {
            public void answer() { System.out.println("PHONE answer"); System.out.flush(); }
            public void hangUp() { System.out.println("PHONE hangup"); System.out.flush(); }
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
            else if (l.equals("button")) { pairing = true; System.out.println("OK"); System.out.flush(); }
            else if (l.equals("quit")) break;
        }
        s.close();
        System.exit(0);
    }
}
