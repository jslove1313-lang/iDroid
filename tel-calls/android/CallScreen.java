// SPDX-License-Identifier: GPL-3.0-or-later
package dev.tel.bridge;

import android.app.Activity;
import android.os.Bundle;
import android.telecom.Call;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** The call screen shown while this app is the default phone app. */
@SuppressWarnings("deprecation")
public class CallScreen extends Activity {
    private static CallScreen visible;
    private TextView title;
    private TextView status;
    private Button answer;
    private Button hangUp;
    private Button speaker;
    private Button mute;
    private Button hold;
    private Button keys;
    private LinearLayout pad;

    static void refresh() {
        if (visible != null) visible.update();
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setShowWhenLocked(true);
        setTurnScreenOn(true);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setGravity(Gravity.CENTER_HORIZONTAL);
        page.setPadding(48, 120, 48, 48);
        title = new TextView(this);
        title.setTextSize(30);
        title.setGravity(Gravity.CENTER);
        page.addView(title);
        status = new TextView(this);
        status.setTextSize(18);
        status.setGravity(Gravity.CENTER);
        status.setPadding(0, 16, 0, 64);
        page.addView(status);
        answer = button(page, "받기", v -> {
            if (InCall.instance != null) InCall.instance.answer();
        });
        hangUp = button(page, "끊기", v -> {
            if (InCall.instance != null) InCall.instance.hangUp();
        });
        speaker = button(page, "스피커", v -> {
            if (InCall.instance != null) InCall.instance.toggleSpeaker();
        });
        mute = button(page, "음소거", v -> {
            if (InCall.instance != null) InCall.instance.toggleMute();
        });
        hold = button(page, "보류", v -> {
            Call call = InCall.instance == null ? null : InCall.instance.current();
            if (call == null) return;
            if (call.getState() == Call.STATE_HOLDING) call.unhold();
            else call.hold();
        });
        keys = button(page, "키패드", v ->
                pad.setVisibility(pad.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
        pad = new LinearLayout(this);
        pad.setOrientation(LinearLayout.VERTICAL);
        pad.setVisibility(View.GONE);
        for (String row : new String[] {"123", "456", "789", "*0#"}) {
            LinearLayout line = new LinearLayout(this);
            for (char digit : row.toCharArray()) {
                Button key = new Button(this);
                key.setText(String.valueOf(digit));
                key.setOnClickListener(v -> {
                    Call call = InCall.instance == null ? null : InCall.instance.current();
                    if (call == null) return;
                    call.playDtmfTone(digit);
                    v.postDelayed(call::stopDtmfTone, 200);
                });
                line.addView(key, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            }
            pad.addView(line);
        }
        page.addView(pad);
        Main.place(this, page);
    }

    private Button button(LinearLayout page, String label, View.OnClickListener click) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextSize(20);
        button.setOnClickListener(click);
        page.addView(button, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        return button;
    }

    @Override
    protected void onStart() {
        super.onStart();
        visible = this;
        update();
    }

    @Override
    protected void onStop() {
        if (visible == this) visible = null;
        super.onStop();
    }

    private void update() {
        InCall calls = InCall.instance;
        Call call = calls == null ? null : calls.current();
        if (call == null || call.getState() == Call.STATE_DISCONNECTED) {
            finishAndRemoveTask();
            return;
        }
        boolean ringing = call.getState() == Call.STATE_RINGING;
        title.setText(InCall.title(call));
        status.setText(InCall.status(call));
        answer.setVisibility(ringing ? View.VISIBLE : View.GONE);
        hangUp.setText(ringing ? "거절" : "끊기");
        for (View v : new View[] {speaker, mute, hold, keys}) v.setVisibility(ringing ? View.GONE : View.VISIBLE);
        if (ringing) pad.setVisibility(View.GONE);
        speaker.setText(calls.speakerOn() ? "스피커 끄기" : "스피커");
        mute.setText(calls.muted() ? "음소거 해제" : "음소거");
        hold.setText(call.getState() == Call.STATE_HOLDING ? "보류 해제" : "보류");
    }
}
