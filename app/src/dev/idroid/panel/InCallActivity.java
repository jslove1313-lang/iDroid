package dev.idroid.panel;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.telecom.Call;
import android.widget.*;
import java.util.Map;

public final class InCallActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private LinearLayout layout;
    private String last = "";
    private boolean mute, speaker;
    private final Runnable refresh = new Runnable() {
        public void run() {
            Map<Integer, Call> calls = TelephonyCalls.snapshot();
            if (calls.isEmpty()) { finish(); return; }
            String signature = "";
            for (Map.Entry<Integer, Call> e : calls.entrySet())
                signature += e.getKey() + ":" + e.getValue().getState() + ";";
            if (!signature.equals(last)) {
                last = signature;
                layout.removeAllViews();
                for (Map.Entry<Integer, Call> e : calls.entrySet()) {
                    int id = e.getKey();
                    Call c = e.getValue();
                    TextView title = new TextView(InCallActivity.this);
                    title.setText("Call " + id + " / " + c.getState());
                    layout.addView(title);
                    if (c.getState() == Call.STATE_RINGING)
                        button("Answer", () -> TelephonyCalls.control(id,"answer",'0'));
                    button("End call", () -> TelephonyCalls.control(id,"disconnect",'0'));
                    button("Hold", () -> TelephonyCalls.control(id,"hold",'0'));
                    button("Resume", () -> TelephonyCalls.control(id,"unhold",'0'));
                }
                button("Toggle mute", () -> { if (TelephonyInCallService.audio(!mute,speaker)) mute = !mute; });
                button("Toggle speaker", () -> { if (TelephonyInCallService.audio(mute,!speaker)) speaker = !speaker; });
            }
            handler.postDelayed(this, 500);
        }
    };
    private void button(String label, Runnable action) {
        Button b = new Button(this);
        b.setText(label);
        b.setOnClickListener(v -> action.run());
        layout.addView(b);
    }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (android.os.Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true); }
        layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(layout);
        setContentView(scroll);
    }
    @Override protected void onStart() { super.onStart(); last = ""; handler.post(refresh); }
    @Override protected void onStop() { handler.removeCallbacks(refresh); super.onStop(); }
}
