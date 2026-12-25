// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.text.TextUtils;

/** Opens the system dialer for a user-confirmed call; never places calls directly. */
final class CallBridge {
    private CallBridge() { }

    /** Opens the Android dialer with the number filled in; never places a call by itself. */
    static boolean openDialer(Context context, String number) {
        String normalized = normalize(number);
        if (normalized == null) return false;
        Intent intent = new Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", normalized, null));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(intent);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Opens the system SMS composer; the user must review and send the message. */
    static boolean openMessages(Context context, String number) {
        String normalized = normalize(number);
        if (normalized == null) return false;
        Intent intent = new Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", normalized, null));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(intent);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static String normalize(String number) {
        if (TextUtils.isEmpty(number)) return null;
        String value = number.trim();
        // Reject service codes and malformed international prefixes.
        String normalized = value.replaceAll("[(). -]", "");
        return normalized.matches("[+]?[0-9]{7,15}") ? normalized : null;
    }
}
