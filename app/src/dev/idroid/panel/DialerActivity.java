package dev.idroid.panel;

import android.app.Activity;
import android.app.role.RoleManager;
import android.os.Bundle;
import android.content.Intent;
import android.widget.*;
import android.telecom.TelecomManager;
import android.net.Uri;

public final class DialerActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(24,24,24,24);
        EditText number = new EditText(this);
        number.setInputType(android.text.InputType.TYPE_CLASS_PHONE);
        Uri data = getIntent().getData();
        if (data != null && "tel".equals(data.getScheme())) number.setText(data.getSchemeSpecificPart());
        layout.addView(number);
        Button role = new Button(this);
        role.setText("Set iDroid as default phone app");
        role.setOnClickListener(v -> {
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                RoleManager manager = getSystemService(RoleManager.class);
                if (manager != null && manager.isRoleAvailable(RoleManager.ROLE_DIALER)
                    && !manager.isRoleHeld(RoleManager.ROLE_DIALER))
                    startActivityForResult(manager.createRequestRoleIntent(RoleManager.ROLE_DIALER), 42);
            }
        });
        layout.addView(role);
        Button call = new Button(this);
        call.setText("Call");
        call.setOnClickListener(v -> {
            if (checkSelfPermission(android.Manifest.permission.CALL_PHONE) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{android.Manifest.permission.CALL_PHONE},43);
                return;
            }
            if (!CallBridge.placeCall(this, number.getText().toString()))
                Toast.makeText(this,"Call rejected; use system phone for emergency calls",Toast.LENGTH_LONG).show();
        });
        layout.addView(call);
        Button sms = new Button(this);
        sms.setText("Compose SMS");
        sms.setOnClickListener(v -> CallBridge.openMessages(this, number.getText().toString()));
        layout.addView(sms);
        setContentView(layout);
    }
}
