// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.text.TextUtils;

/** Android telephony entry points. Direct calls require explicit Android permission. */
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

    static boolean placeCall(Context context, String number) {
        String normalized = normalize(number);
        if (normalized == null || android.os.Build.VERSION.SDK_INT < 29 ||
                context.checkSelfPermission(android.Manifest.permission.CALL_PHONE)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) return false;
        try {
            android.telephony.TelephonyManager phone = context.getSystemService(android.telephony.TelephonyManager.class);
            android.telecom.TelecomManager telecom = context.getSystemService(android.telecom.TelecomManager.class);
            if (phone == null || telecom == null || phone.isEmergencyNumber(normalized)) return false;
            telecom.placeCall(Uri.fromParts("tel", normalized, null), new android.os.Bundle());
            return true;
        } catch (RuntimeException e) {
            android.util.Log.w("iDroidTelephony", "Direct call rejected: " + e.getClass().getSimpleName());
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
