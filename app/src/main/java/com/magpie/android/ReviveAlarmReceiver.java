package com.magpie.android;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 方案 B：AlarmManager 精确唤醒（收到后自检并排下一次）。 */
public final class ReviveAlarmReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context ctx, Intent intent) {
        try {
            AutoRevive.checkAndRevive(ctx);
        } catch (Throwable ignored) {
        }
        try {
            AutoRevive.scheduleAlarmNext(ctx);
        } catch (Throwable ignored) {
        }
    }
}
