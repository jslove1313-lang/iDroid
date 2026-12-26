// SPDX-License-Identifier: GPL-3.0-or-later
package dev.tel.bridge;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

public class Main extends Activity {
    private static final String[] NEEDED = {
        Manifest.permission.CALL_PHONE,
        Manifest.permission.READ_PHONE_STATE,
        Manifest.permission.READ_CALL_LOG,
        Manifest.permission.ANSWER_PHONE_CALLS,
    };
    private TextView text;
    private Button overlay;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(48, 160, 48, 48);
        text = new TextView(this);
        text.setTextSize(18);
        page.addView(text);
        Button connect = new Button(this);
        connect.setText("iOS 앱 연결");
        connect.setOnClickListener(v -> {
            Bridge.pairingUntil = SystemClock.elapsedRealtime() + 120_000;
            text.setText("2분 동안 연결을 기다려요.\niDroid로 돌아가 '내 폰 전화' 앱을 열어 두세요.");
        });
        page.addView(connect);
        overlay = new Button(this);
        overlay.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName()))));
        page.addView(overlay);
        setContentView(page);
        List<String> wanted = missing();
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            wanted.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (wanted.isEmpty()) start();
        else requestPermissions(wanted.toArray(new String[0]), 1);
    }

    @Override
    protected void onResume() {
        super.onResume();
        overlay.setText(Settings.canDrawOverlays(this)
                ? "통화 중 iOS 화면 유지: 켜짐"
                : "통화 중 iOS 화면 유지 켜기 (다른 앱 위에 표시)");
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        start();
    }

    private List<String> missing() {
        List<String> out = new ArrayList<>();
        for (String name : NEEDED) {
            if (checkSelfPermission(name) != PackageManager.PERMISSION_GRANTED) out.add(name);
        }
        return out;
    }

    private void start() {
        startForegroundService(new Intent(this, Bridge.class));
        if (missing().isEmpty()) {
            text.setText("브리지가 켜져 있어요.\n\niDroid에서 '내 폰 전화' 앱을 한 번 열고, 닫지 말고 홈으로 나가세요."
                    + "\n\n긴급전화는 갤럭시 전화 앱을 사용하세요.");
        } else {
            text.setText("권한이 부족해요. 설정 > 애플리케이션 > iOS 전화 브리지 > 권한에서 전화와 통화 기록을 허용한 뒤 다시 열어 주세요."
                    + "\n\n항목이 회색이면 앱 정보의 ⋮ 메뉴에서 '제한된 설정 허용'을 누르세요.");
        }
    }
}
