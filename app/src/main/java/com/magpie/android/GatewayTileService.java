package com.magpie.android;

import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/**
 * 快捷设置磁贴：下拉状态栏一键启停网关。
 *
 * <p>补上「只能进 App 才能开关网关」的短板。状态直接读 {@link GatewayService} 的进程内静态方法，
 * 磁贴和服务在同一进程，开销可以忽略。
 */
public class GatewayTileService extends TileService {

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
        boolean running = GatewayService.isAlive() || GatewayService.isReady()
                || GatewayService.isStarting();
        if (running) {
            GatewayService.stop(this);
        } else {
            try {
                Intent i = new Intent(this, GatewayService.class);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(i);
                } else {
                    startService(i);
                }
            } catch (Throwable ignored) {
            }
        }
        refresh();
        // 状态异步变化，补两次刷新
        uiHandler().postDelayed(this::refresh, 1200);
        uiHandler().postDelayed(this::refresh, 4000);
    }

    private android.os.Handler uiHandler() {
        return new android.os.Handler(getMainLooper());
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
        t.updateTile();
    }
}
