// SPDX-License-Identifier: GPL-3.0-or-later
package dev.tel.bridge;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** The buttons on the call notification. */
public class CallButtons extends BroadcastReceiver {
    static final String ANSWER = "dev.tel.bridge.ANSWER";
    static final String HANG_UP = "dev.tel.bridge.HANG_UP";
    static final String SPEAKER = "dev.tel.bridge.SPEAKER";

    @Override
    public void onReceive(Context context, Intent intent) {
        InCall calls = InCall.instance;
        if (calls == null || intent.getAction() == null) return;
        switch (intent.getAction()) {
            case ANSWER: calls.answer(); break;
            case HANG_UP: calls.hangUp(); break;
            case SPEAKER: calls.toggleSpeaker(); break;
            default: break;
        }
    }
}
