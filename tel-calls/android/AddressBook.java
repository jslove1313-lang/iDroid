// SPDX-License-Identifier: GPL-3.0-or-later
package dev.tel.bridge;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.util.Log;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The contacts that have a phone number.
 *
 * <pre>
 * CONTACT &lt;name&gt; &lt;m|h|w|o&gt;:&lt;number&gt; ...   (name and numbers in Base64)
 * CONTACTS-END &lt;count&gt; | CONTACTS-ERROR &lt;why&gt;
 * </pre>
 */
final class AddressBook {
    private static final class Person {
        String name;
        // Digits to "label:number", so that one number kept by two accounts shows once.
        final Map<String, String> numbers = new LinkedHashMap<>();
    }

    static void send(Context context, Consumer<String> reply) {
        if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            reply.accept("CONTACTS-ERROR " + Texts.pack("갤럭시의 브리지 앱에 연락처 권한이 없어요."));
            return;
        }
        List<Person> people;
        try {
            people = read(context);
        } catch (RuntimeException e) {
            Log.e("TelBridge", "read contacts failed", e);
            reply.accept("CONTACTS-ERROR " + Texts.pack("갤럭시에서 연락처를 읽지 못했어요."));
            return;
        }
        for (Person p : people) {
            reply.accept("CONTACT " + Texts.pack(p.name) + " " + String.join(" ", p.numbers.values()));
        }
        reply.accept("CONTACTS-END " + people.size());
    }

    private static List<Person> read(Context context) {
        Map<Long, Person> people = new LinkedHashMap<>();
        try (Cursor c = context.getContentResolver().query(Phone.CONTENT_URI,
                new String[] {Phone.CONTACT_ID, Phone.DISPLAY_NAME_PRIMARY, Phone.NUMBER, Phone.TYPE},
                null, null, Phone.DISPLAY_NAME_PRIMARY)) {
            while (c != null && c.moveToNext()) {
                String name = c.getString(1);
                String number = c.getString(2);
                if (name == null || number == null || number.isEmpty()) continue;
                Person p = people.computeIfAbsent(c.getLong(0), id -> new Person());
                p.name = name;
                int type = c.getInt(3);
                String label = type == Phone.TYPE_MOBILE ? "m" : type == Phone.TYPE_HOME ? "h"
                        : type == Phone.TYPE_WORK ? "w" : "o";
                String digits = number.replaceAll("[^0-9]", "");
                p.numbers.putIfAbsent(digits.startsWith("82") ? "0" + digits.substring(2) : digits,
                        label + ":" + Texts.pack(number));
            }
        }
        return new ArrayList<>(people.values());
    }
}
