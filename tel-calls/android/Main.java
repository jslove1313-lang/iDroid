// SPDX-License-Identifier: GPL-3.0-or-later
package dev.tel.bridge;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationManager;
import android.app.role.RoleManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;

public class Main extends Activity {
    // Without these there are no calls.
    private static final String[] NEEDED = {
        Manifest.permission.CALL_PHONE,
        Manifest.permission.READ_PHONE_STATE,
        Manifest.permission.READ_CALL_LOG,
        Manifest.permission.ANSWER_PHONE_CALLS,
    };
    // Without these only their own feature is missing.
    private static final String[] OPTIONAL = {
        Manifest.permission.READ_SMS,
        Manifest.permission.SEND_SMS,
        Manifest.permission.READ_CONTACTS,
    };
    private TextView text;
    private TextView code;
    private Button phoneApp;
    private Button overlay;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(48, 48, 48, 48);
        text = new TextView(this);
        text.setTextSize(17);
        page.addView(text);
        code = new TextView(this);
        code.setTextSize(34);
        code.setPadding(0, 24, 0, 24);
        code.setVisibility(View.GONE);
        page.addView(code);
        button(page, "iOS 앱 연결 (6자리 번호 만들기)", v -> {
            code.setText(Bridge.newPairingCode());
            code.setVisibility(View.VISIBLE);
            Toast.makeText(this, "2분 안에 iOS의 '내 폰' 앱에 이 번호를 입력하세요.", Toast.LENGTH_LONG).show();
        });
        phoneApp = button(page, "", v -> togglePhoneApp());
        overlay = button(page, "", v -> startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName()))));
        button(page, "권한 설정 열기 (앱 정보)", v -> startActivity(
                new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))));
        place(this, page);

        List<String> wanted = missing(NEEDED);
        wanted.addAll(missing(OPTIONAL));
        if (Build.VERSION.SDK_INT >= 33) wanted.addAll(missing(Manifest.permission.POST_NOTIFICATIONS));
        if (wanted.isEmpty()) start();
        else requestPermissions(wanted.toArray(new String[0]), 1);
    }

    /** Shows a screen's content clear of the status and navigation bars, scrolling if it must. */
    static void place(Activity activity, View content) {
        ScrollView scroll = new ScrollView(activity);
        scroll.setFillViewport(true);
        scroll.addView(content);
        FrameLayout frame = new FrameLayout(activity);
        frame.setFitsSystemWindows(true);  // Android 15 draws apps behind those bars
        frame.addView(scroll);
        activity.setContentView(frame);
    }

    private Button button(LinearLayout page, String label, View.OnClickListener click) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setOnClickListener(click);
        page.addView(button);
        return button;
    }

    private boolean isPhoneApp() {
        return getSystemService(RoleManager.class).isRoleHeld(RoleManager.ROLE_DIALER);
    }

    /** Android asks the user itself before this app becomes the phone app. */
    private void togglePhoneApp() {
        if (isPhoneApp()) {
            startActivity(new Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS));
        } else if (!getSystemService(NotificationManager.class).areNotificationsEnabled()) {
            Toast.makeText(this, "먼저 알림을 허용해 주세요. 걸려 온 전화를 알림으로 보여 드려요.", Toast.LENGTH_LONG).show();
        } else if (!missing(NEEDED).isEmpty()) {
            Toast.makeText(this, "먼저 전화 권한을 허용해 주세요.", Toast.LENGTH_LONG).show();
        } else {
            startActivityForResult(getSystemService(RoleManager.class)
                    .createRequestRoleIntent(RoleManager.ROLE_DIALER), 2);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        phoneApp.setText(isPhoneApp() ? "기본 전화 앱: 켜짐 (눌러서 삼성 전화로 되돌리기)"
                : "기본 전화 앱으로 켜기 (걸 때 삼성 통화 화면 안 뜨게)");
        overlay.setText(Settings.canDrawOverlays(this) ? "통화 중 iOS 화면 유지: 켜짐"
                : "통화 중 iOS 화면 유지 켜기 (다른 앱 위에 표시)");
        show();
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] p, int[] r) {
        start();
    }

    private List<String> missing(String... names) {
        List<String> out = new ArrayList<>();
        for (String name : names) {
            if (checkSelfPermission(name) != PackageManager.PERMISSION_GRANTED) out.add(name);
        }
        return out;
    }

    private void start() {
        startForegroundService(new Intent(this, Bridge.class));
        show();
    }

    private void show() {
        if (!missing(NEEDED).isEmpty()) {
            text.setText("전화 권한이 부족해요. 아래 '권한 설정 열기'에서 전화와 통화 기록을 허용한 뒤 다시 열어 주세요."
                    + "\n\n항목이 회색이면 앱 정보의 ⋮ 메뉴에서 '제한된 설정 허용'을 누르세요.");
            return;
        }
        StringBuilder status = new StringBuilder("브리지가 켜져 있어요.");
        if (!missing(Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS).isEmpty()) {
            status.append("\n\n문자를 연동하려면 SMS 권한이 필요해요.");
        }
        if (!missing(Manifest.permission.READ_CONTACTS).isEmpty()) {
            status.append("\n\n연락처를 연동하려면 연락처 권한이 필요해요.");
        }
        if (!missing(OPTIONAL).isEmpty()) {
            status.append(" '권한 설정 열기'에서 허용하세요. 회색이면 ⋮ 메뉴의 '제한된 설정 허용'을 먼저 누르세요.");
        }
        status.append("\n\n긴급전화는 갤럭시 전화 앱을 사용하세요.");
        text.setText(status);
    }
}
