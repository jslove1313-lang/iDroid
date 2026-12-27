// SPDX-License-Identifier: GPL-3.0-or-later
package dev.tel.bridge;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.telecom.TelecomManager;
import android.text.InputType;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

/**
 * A plain dial pad. A default phone app must have one: Android sends it the numbers other apps
 * want dialed. Calls go through placeCall, so emergency numbers reach Android's own handling.
 */
public class Dialer extends Activity {
    private EditText number;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(48, 80, 48, 48);
        number = new EditText(this);
        number.setTextSize(30);
        number.setGravity(Gravity.CENTER);
        number.setInputType(InputType.TYPE_CLASS_PHONE);
        number.setShowSoftInputOnFocus(false);
        page.addView(number);
        for (String row : new String[] {"123", "456", "789", "*0#"}) {
            LinearLayout line = new LinearLayout(this);
            for (char digit : row.toCharArray()) {
                Button key = new Button(this);
                key.setText(String.valueOf(digit));
                key.setTextSize(26);
                key.setOnClickListener(v -> number.append(String.valueOf(digit)));
                if (digit == '0') {
                    key.setOnLongClickListener(v -> {
                        number.append("+");
                        return true;
                    });
                }
                line.addView(key, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            }
            page.addView(line);
        }
        Button erase = new Button(this);
        erase.setText("지우기");
        erase.setOnClickListener(v -> {
            int length = number.length();
            if (length > 0) number.getText().delete(length - 1, length);
        });
        erase.setOnLongClickListener(v -> {
            number.setText("");
            return true;
        });
        page.addView(erase);
        Button call = new Button(this);
        call.setText("전화 걸기");
        call.setTextSize(22);
        call.setOnClickListener(v -> call());
        page.addView(call);
        Main.place(this, page);
        fill(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        fill(intent);
    }

    private void fill(Intent intent) {
        Uri data = intent.getData();
        if (data != null && "tel".equals(data.getScheme())) number.setText(data.getSchemeSpecificPart());
    }

    private void call() {
        String n = number.getText().toString().trim();
        if (n.isEmpty()) return;
        if (checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {Manifest.permission.CALL_PHONE}, 1);
            return;
        }
        try {
            getSystemService(TelecomManager.class).placeCall(Uri.fromParts("tel", n, null), null);
        } catch (RuntimeException e) {
            Toast.makeText(this, "전화를 걸지 못했어요.", Toast.LENGTH_LONG).show();
        }
    }
}
