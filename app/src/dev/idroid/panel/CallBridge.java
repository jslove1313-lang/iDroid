// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.telecom.TelecomManager;
import android.text.TextUtils;
import android.os.Bundle;
import android.telephony.TelephonyManager;

/**
 * Host-side bridge for requests originating in the iDroid guest.
 *
 * This first stage deliberately uses Android's public dial/call intents. The guest-to-host
 * IPC transport must invoke these methods in a later stage; this class does not pretend that
 * the iOS Phone app is already wired to Android.
 */
final class CallBridge {
    static final int REQUEST_CALL_PERMISSION = 0x1D01;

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

    /** Ask the user for CALL_PHONE permission from a visible Activity when direct calling is wanted. */
    static boolean requestCallPermission(Activity activity) {
        if (activity.checkSelfPermission(Manifest.permission.CALL_PHONE)
                == PackageManager.PERMISSION_GRANTED) return true;
        activity.requestPermissions(new String[] { Manifest.permission.CALL_PHONE },
                REQUEST_CALL_PERMISSION);
        return false;
    }

    /** Places a call through Android Telecom after the user has granted CALL_PHONE. */
    static boolean placeCall(Context context, String number) {
        String normalized = normalize(number);
        if (normalized == null
                || context.checkSelfPermission(Manifest.permission.CALL_PHONE)
                    != PackageManager.PERMISSION_GRANTED) return false;

        TelecomManager telecom = context.getSystemService(TelecomManager.class);
        if (telecom == null || !context.getPackageManager()
                .hasSystemFeature(PackageManager.FEATURE_TELEPHONY)) return false;

        TelephonyManager phone = context.getSystemService(TelephonyManager.class);
        if (phone == null) return false;
        try {
            if (android.os.Build.VERSION.SDK_INT < 29 || phone.isEmergencyNumber(normalized)) return false;
            telecom.placeCall(Uri.fromParts("tel", normalized, null), new Bundle());
            return true; // submitted, not proof of a connected call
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
