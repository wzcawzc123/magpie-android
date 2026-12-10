package com.magpie.android;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/** 免 root 自动恢复核心：健康检查 + 拉起，JobScheduler / AlarmManager 两种定时器共用。 */
final class AutoRevive {
    static final int JOB_ID = 9301;
    static final int ALARM_REQ = 9302;
    private static final long PERIOD = 15 * 60 * 1000L;

    private AutoRevive() {
    }

    /** 按当前 prefs 开关，调度或取消两种定时器。开关变化时调它。 */
    static void apply(Context ctx) {
        try {
            if (Prefs.autoReviveJob(ctx)) {
                scheduleJob(ctx);
            } else {
                cancelJob(ctx);
            }
        } catch (Throwable t) {
            GatewayService.appendLog("[自动恢复] Job 调度失败：" + t);
        }
        try {
            if (Prefs.autoReviveAlarm(ctx)) {
                scheduleAlarmNext(ctx);
            } else {
                cancelAlarm(ctx);
            }
        } catch (Throwable t) {
            GatewayService.appendLog("[自动恢复] Alarm 调度失败：" + t);
        }
    }

    /** 健康检查 + 必要时拉起。JobService 和 AlarmReceiver 共用这一份。 */
    static boolean checkAndRevive(Context ctx) {
        try {
            int web = GatewayService.webPort(ctx);
            if (GatewayService.gatewayIsOursPublic(ctx, web)) {
                return true; // 活着
            }
            GatewayService.appendLog("[自动恢复] 网关无响应，触发重启");
            Intent i = new Intent(ctx, GatewayService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(i);
            } else {
                ctx.startService(i);
            }
            return false;
        } catch (Throwable t) {
            GatewayService.appendLog("[自动恢复] 拉起失败：" + t);
            return false;
        }
    }

    private static void scheduleJob(Context ctx) {
        JobScheduler js = (JobScheduler) ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js == null) {
            return;
        }
        JobInfo.Builder b = new JobInfo.Builder(JOB_ID,
                new ComponentName(ctx, ReviveJobService.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_NONE)
                .setPersisted(true)
                .setPeriodic(PERIOD);
        js.schedule(b.build());
        GatewayService.appendLog("[自动恢复] JobScheduler 已调度（15 分钟）");
    }

    private static void cancelJob(Context ctx) {
        JobScheduler js = (JobScheduler) ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js != null) {
            js.cancel(JOB_ID);
        }
    }

    /** 排下一次精确唤醒（alarm 是一次性的，Receiver 收到后自己排下一次）。 */
    static void scheduleAlarmNext(Context ctx) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) {
            return;
        }
        PendingIntent pi = alarmPi(ctx);
        long at = System.currentTimeMillis() + PERIOD;
        try {
            if (Build.VERSION.SDK_INT >= 23) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            } else {
                am.setExact(AlarmManager.RTC_WAKEUP, at, pi);
            }
            GatewayService.appendLog("[自动恢复] Alarm 已排下一次（15 分钟）");
        } catch (Throwable t) {
            GatewayService.appendLog("[自动恢复] Alarm 排程失败：" + t);
        }
    }

    private static void cancelAlarm(Context ctx) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) {
            return;
        }
        PendingIntent pi = alarmPi(ctx);
        am.cancel(pi);
        pi.cancel();
    }

    private static PendingIntent alarmPi(Context ctx) {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return PendingIntent.getBroadcast(ctx, ALARM_REQ,
                new Intent(ctx, ReviveAlarmReceiver.class), flags);
    }
}
