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
    /** 自愈失败提示的通知 id。恢复成功后要撤回它（2026-12-23 教训：
     *  内核自更新恰逢自检，失败通知发出去 7 分钟后网关自己好了，
     *  通知却一直挂着，和新一条「运行中」并排，看起来像误报）。 */
    static final int NOTIF_FAIL = 9303;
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

    /**
     * 健康检查 + 必要时恢复。JobService 和 AlarmReceiver 共用这一份。
     *
     * <p><b>必须在后台线程调用</b>：里面有一次同步 HTTP（{@code /api/state}，
     * 最长等 3.7 秒）。主线程调会直接抛 {@code NetworkOnMainThreadException}，
     * 被外层 catch 吞掉之后会被当成「网关没响应」而误重启。
     *
     * <p>恢复分三档，按「能做到什么」递进：
     * <ol>
     *   <li>内核进程还活着，只是不响应（被冻住 / 卡死）→ 重启内核；</li>
     *   <li>内核进程已经没了 → 重新拉起服务（会走一遍清扫 + 启动）；</li>
     *   <li>重启后仍然不通 → 发一条通知告诉用户，不静默失败。</li>
     * </ol>
     *
     * @return true = 网关健康（或已恢复）；false = 没救回来
     */
    static boolean checkAndRevive(Context ctx) {
        return checkAndRevive(ctx, 20);
    }

    /**
     * 闹钟通道专用：快速探一次，不通就把恢复交给前台服务，**不等结果**。
     *
     * <p>为什么不能在这里等：{@code goAsync()} 的广播必须在 10 秒内 finish()，
     * 否则 ANR。而「探测两次（各 3.7s）+ 等重启（8s）」最坏要 16 秒，必然超。
     * 恢复本身交给 {@link GatewayService}（前台服务没有这个时限），
     * 它内部会走清扫 + 启动 + 端口归属校验。
     *
     * @return true = 探测时是健康的
     */
    static boolean quickCheckAndTrigger(Context ctx) {
        if (stoppedByUser(ctx)) {
            return false;   // 用户主动停的，不自作聪明
        }
        int web = GatewayService.webPort(ctx);
        if (probe(ctx, web)) {
            return true;
        }
        GatewayService.appendLog("[自动恢复] 闹钟探测无响应，交给服务恢复");
        try {
            Intent i = new Intent(ctx, GatewayService.class);
            if (GatewayService.isAlive()) {
                // 进程还在却不响应：多半被冻住过或卡死了，重启比重新拉起干净
                i.setAction(GatewayService.ACTION_RESTART);
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(i);
            } else {
                ctx.startService(i);
            }
        } catch (Throwable t) {
            GatewayService.appendLog("[自动恢复] 交给服务失败：" + t);
            notifyUser(ctx, "自动恢复失败", "网关没有响应，也没能重新拉起：" + t);
        }
        return false;
    }

    /**
     * @param waitSeconds 重启后最多等几秒。Alarm 通道要压到 8 秒以内：
     *                    {@code goAsync()} 的广播有 10 秒上限，超了会 ANR。
     */
    /**
     * 用户是否手动停过网关（存在 gateway.off 标记）。
     *
     * <p>自动恢复必须尊重这个标记：磁贴/设置里点「停止」之后，如果 15 分钟后又
     * 被自检拉起来，用户会觉得「这软件停不掉」。
     */
    private static boolean stoppedByUser(Context ctx) {
        try {
            return new java.io.File(ctx.getFilesDir(), "gateway.off").exists();
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean checkAndRevive(Context ctx, int waitSeconds) {
        if (stoppedByUser(ctx)) {
            return false;   // 用户主动停的，不自作聪明
        }
        int web = GatewayService.webPort(ctx);
        // ① 健康就什么都不做。
        //
        // 探两次再判死：单次探测的连接/读取超时是 1.2s + 2.5s，手机在
        // 内存吃紧、或者刚被冻结醒来时很容易一次超时。只探一次会把「慢」误判成
        // 「死」，然后白重启一遍（用户那边表现为网关无故断一下）。
        if (probe(ctx, web)) {
            cancelFailNotice(ctx);   // 之前发过失败通知的话，健康了就撤回
            return true;
        }
        try {
            Thread.sleep(1500);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (probe(ctx, web)) {
            GatewayService.appendLog("[自动恢复] 首次探测超时但网关仍在，不重启");
            cancelFailNotice(ctx);
            return true;
        }
        GatewayService.appendLog("[自动恢复] 连续两次探测无响应，开始恢复");

        // ② 先看内核进程还在不在：在 → 只是卡住，重启；不在 → 重新拉起服务
        boolean kernelAlive = GatewayService.isAlive();
        try {
            Intent i = new Intent(ctx, GatewayService.class);
            if (kernelAlive) {
                GatewayService.appendLog("[自动恢复] 内核进程还在但不响应，重启它");
                i.setAction(GatewayService.ACTION_RESTART);
            } else {
                GatewayService.appendLog("[自动恢复] 内核进程已不在，重新拉起");
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(i);
            } else {
                ctx.startService(i);
            }
        } catch (Throwable t) {
            GatewayService.appendLog("[自动恢复] 拉起失败：" + t);
            notifyUser(ctx, "自动恢复失败", "网关没有响应，也没能重新拉起：" + t);
            return false;
        }

        // ③ 等它起来（冷启动要解压 + 起插件宿主，正常 3~8 秒）
        for (int i = 0; i < waitSeconds; i++) {
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            if (probe(ctx, web)) {
                GatewayService.appendLog("[自动恢复] 已恢复（用时 " + (i + 1) + " 秒）");
                cancelFailNotice(ctx);
                return true;
            }
        }
        GatewayService.appendLog("[自动恢复] 重启后仍无响应");
        // 内核冷启动 + 插件宿主 + 恰逢自更新时，8~20 秒可能不够。
        // 发失败通知前再宽限 60 秒做最后一次探测，通了就不打扰用户。
        // （2026-12-23 实测：内核自更新 0.1.7137→0.1.7165 时恢复花了几分钟，
        //  旧逻辑在它起来前就发了「仍未恢复」，之后通知一直没撤回。）
        for (int i = 0; i < 30; i++) {
            try {
                Thread.sleep(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            if (probe(ctx, web)) {
                GatewayService.appendLog("[自动恢复] 宽限期内已恢复（+" + ((i + 1) * 2) + "s），不发失败通知");
                cancelFailNotice(ctx);
                return true;
            }
        }
        GatewayService.appendLog("[自动恢复] 宽限期过后仍无响应，发通知");
        notifyUser(ctx, "网关仍未恢复",
                "自动重启后网关还是连不上。可以打开 magpie 看看状态，或在设置里手动重启。");
        return false;
    }

    /** 恢复成功后撤回「仍未恢复」提示，避免失败通知残留、与运行中通知并排误导。 */
    private static void cancelFailNotice(Context ctx) {
        try {
            android.app.NotificationManager nm = (android.app.NotificationManager)
                    ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.cancel(NOTIF_FAIL);
            }
        } catch (Throwable ignored) {
        }
    }

    /** 打一次 /api/state 看它是不是我们的网关；任何异常都算不健康。 */
    private static boolean probe(Context ctx, int web) {
        try {
            return GatewayService.gatewayIsOursPublic(ctx, web);
        } catch (Throwable t) {
            return false;
        }
    }

    /** 自愈失败时的可见提示：静默失败会让用户以为软件坏了。 */
    private static void notifyUser(Context ctx, String title, String text) {
        try {
            android.app.NotificationManager nm = (android.app.NotificationManager)
                    ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) {
                return;
            }
            android.app.Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? new android.app.Notification.Builder(ctx, GatewayService.channelId())
                    : new android.app.Notification.Builder(ctx);
            b.setSmallIcon(android.R.drawable.stat_notify_error)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setStyle(new android.app.Notification.BigTextStyle().bigText(text))
                    .setAutoCancel(true);
            nm.notify(NOTIF_FAIL, b.build());
        } catch (Throwable ignored) {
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
