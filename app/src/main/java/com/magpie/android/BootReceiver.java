package com.magpie.android;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/**
 * 开机 / 覆盖安装后的自启。
 *
 * <p>原来这里只重排 AutoRevive 的 15 分钟定时器 —— 也就是说重启手机之后，
 * 网关至少断 15 分钟才被拉起来。而 {@code Prefs.autostart()} 这个开关
 * 一直没人读（只在诊断包里显示状态），等于死代码。
 *
 * <p>现在：开机广播时如果「开机自启」是开的，直接拉起前台服务。
 * Android 12+ 对后台启动前台服务有限制，但 BOOT_COMPLETED 属于豁免场景
 * （系统刚启动、无用户交互），可以正常 startForegroundService。
 */
public final class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context ctx, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        boolean boot = Intent.ACTION_BOOT_COMPLETED.equals(action)
                || "android.intent.action.QUICKBOOT_POWERON".equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action);

        // 定时器重启不保留，任何一次进来都要重排
        try {
            AutoRevive.apply(ctx);
        } catch (Throwable ignored) {
        }

        if (!boot) {
            return;
        }

        // 开机自启：真正把网关拉起来（原来只重排定时器，要等 15 分钟）
        try {
            if (!Prefs.autostart(ctx)) {
                GatewayService.appendLog("开机广播：开机自启已关闭，不拉起网关");
                return;
            }
            GatewayService.appendLog("开机广播：拉起网关");
            Intent svc = new Intent(ctx, GatewayService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(svc);
            } else {
                ctx.startService(svc);
            }
        } catch (Throwable t) {
            GatewayService.appendLog("开机广播拉起网关失败: " + t.getClass().getSimpleName());
        }
    }
}
