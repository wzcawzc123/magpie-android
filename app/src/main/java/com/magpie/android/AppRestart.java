package com.magpie.android;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

/**
 * 冷重启 App：用闹钟延迟拉起全新的 NativeHome，再结束当前界面并杀掉旧进程。
 *
 * <p>先 startActivity 再杀进程会有竞态（新 Activity 同进程刚起来就被一起杀掉），
 * 所以沿用设置页验证过的做法：闹钟在旧进程死后触发，冷启动新实例。
 */
final class AppRestart {

    private AppRestart() {
    }

    static void restart(Activity act) {
        if (act == null) {
            return;
        }
        try {
            Intent i = new Intent(act, NativeHome.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            PendingIntent pi = PendingIntent.getActivity(
                    act, 0, i,
                    PendingIntent.FLAG_CANCEL_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            AlarmManager am = (AlarmManager) act.getSystemService(Context.ALARM_SERVICE);
            if (am != null) {
                am.set(AlarmManager.RTC, System.currentTimeMillis() + 500, pi);
            } else {
                act.startActivity(i);
            }
        } catch (Exception e) {
            android.util.Log.w("MagpieRestart", "重启 App 失败: " + e);
            try {
                Intent i = new Intent(act, NativeHome.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                act.startActivity(i);
            } catch (Exception ignored) {
            }
        }
        try {
            act.finishAndRemoveTask();
        } catch (Exception ignored) {
            act.finish();
        }
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            android.os.Process.killProcess(android.os.Process.myPid());
            System.exit(0);
        }, 300);
    }
}
