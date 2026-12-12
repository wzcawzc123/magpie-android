package com.magpie.android;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * AlarmManager 精确唤醒（15 分钟一次）：收到后自检、必要时恢复，并排下一次。
 *
 * <p><b>为什么必须转后台线程</b>：{@code onReceive} 跑在主线程，而自检里有一次
 * 同步 HTTP（{@code /api/state}，最长 3.7 秒）。直接调会抛
 * {@link android.os.NetworkOnMainThreadException}，被 catch 吞掉之后被当成
 * 「网关没响应」，于是每 15 分钟误重启一次，日志里全是假的「拉起失败」。
 *
 * <p><b>为什么用 goAsync()</b>：{@code onReceive} 一返回，系统就认为这个广播
 * 处理完了、可以回收进程。后台线程还没跑完就被杀，等于自检白做。
 * {@code goAsync()} 拿到的 {@link PendingResult} 必须显式 {@code finish()}，
 * 而且要在 10 秒内完成 —— 所以这里只做一次快速探测（最长 3.7 秒），
 * 真要恢复就交给前台服务去做（它没有这个时限）。
 */
public final class ReviveAlarmReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context ctx, Intent intent) {
        final PendingResult pr = goAsync();
        final Context app = ctx.getApplicationContext() == null
                ? ctx : ctx.getApplicationContext();
        Thread t = new Thread(() -> {
            try {
                // 只做一次快速探测（最长 3.7 秒）；恢复交给前台服务，
                // 因为广播必须 10 秒内 finish()，等不起重启。
                AutoRevive.quickCheckAndTrigger(app);
            } catch (Throwable ignored) {
            } finally {
                // 无论自检成功失败都要排下一次，否则自愈链会断掉
                try {
                    AutoRevive.scheduleAlarmNext(app);
                } catch (Throwable ignored) {
                }
                try {
                    pr.finish();
                } catch (Throwable ignored) {
                }
            }
        }, "revive-alarm");
        t.setDaemon(true);
        t.start();
    }
}
