package com.magpie.android;

import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/**
 * 快捷设置磁贴：下拉状态栏一键开关 Magpie 网关。
 *
 * <p>为什么值得单独做一个磁贴：Magpie 没有 BOOT_COMPLETED、也没有磁贴，开机或被清理后
 * 只能靠 root 保活模块（/data/adb/modules/magpie_keepalive）兜底。有了磁贴，
 * 用户至少能在通知栏里看见状态、随手拉起或停掉，不用每次都进 App。
 *
 * <p>和保活模块的配合：点「停止」时这里会走 {@link GatewayService#stop}，
 * 它先把 {@link Prefs#GATEWAY_ON} 写成 false，模块读到就放行、不再 4 秒后把服务拉回来；
 * 再点一次「启动」写回 true，模块恢复守护。这样磁贴和 root 模块不会互相打架。
 *
 * <p>状态从 {@link GatewayService#isAlive()} / {@link GatewayService#isStarting()} 读，
 * 都是进程内静态方法，磁贴和服务在同一个进程，开销可以忽略。
 */
public class MagpieTile extends TileService {

    private final Handler ui = new Handler(Looper.getMainLooper());

    @Override
    public void onTileAdded() {
        super.onTileAdded();
        refresh();
    }

    @Override
    public void onStartListening() {
        super.onStartListening();
        refresh();
    }

    @Override
    public void onClick() {
        super.onClick();

        boolean running = GatewayService.isAlive()
                || GatewayService.isReady()
                || GatewayService.isStarting();

        if (running) {
            // stop() 内部会写 gateway_on=false，保活模块据此让路
            GatewayService.stop(this);
        } else {
            Prefs.setGatewayOn(this, true);
            try {
                Intent i = new Intent(this, GatewayService.class);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(i);
                } else {
                    startService(i);
                }
            } catch (Exception ignored) {
                // 后台启动被系统挡掉时磁贴会保持「已停止」，用户再点一次即可（此时算前台交互）
            }
        }

        refresh();
        // 状态是异步变化的：子进程起来/服务销毁都要时间，补两次刷新
        ui.postDelayed(this::refresh, 1200);
        ui.postDelayed(this::refresh, 4000);
    }

    private void refresh() {
        Tile t = getQsTile();
        if (t == null) {
            return;
        }
        boolean alive = GatewayService.isAlive() || GatewayService.isReady();
        boolean starting = GatewayService.isStarting();

        if (alive) {
            t.setState(Tile.STATE_ACTIVE);
            t.setLabel("网关运行中");
        } else if (starting) {
            t.setState(Tile.STATE_INACTIVE);
            t.setLabel("网关启动中");
        } else {
            t.setState(Tile.STATE_INACTIVE);
            t.setLabel("网关已停止");
        }
        try {
            t.updateTile();
        } catch (Exception ignored) {
        }
    }
}
