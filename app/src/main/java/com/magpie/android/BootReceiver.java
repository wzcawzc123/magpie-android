package com.magpie.android;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 开机 / 覆盖安装后重新调度定时器（AlarmManager 闹钟重启不保留，必须重排）。 */
public final class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context ctx, Intent intent) {
        try {
            AutoRevive.apply(ctx);
        } catch (Throwable ignored) {
        }
    }
}
