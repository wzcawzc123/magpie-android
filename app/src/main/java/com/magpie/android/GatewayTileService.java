package com.magpie.android;

import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/**
 * 快捷设置磁贴：下拉状态栏一键启停网关。
 *
 * <p><b>状态判断为什么要加端口探测</b>（2026-12-22 修）：
 * 原来只看 {@link GatewayService} 的进程内静态变量（process / ready / starting），
 * 而磁贴是独立组件 —— 系统随时会把它拉起到一个新进程里。
 * 那个新进程里 {@code process == null}，于是明明网关活得好好的，
 * 磁贴却显示「网关已停止」（用户实测踩到）。
 *
 * <p>现在改成双判据：进程内状态为真 → 运行中；否则再做一次真实端口探测
 * （连本机 web 端口，校验响应体确实是 magpie 的 /api/state）。
 * 探测放子线程，避免 ANR —— TileService 的 refresh 在主线程跑。
 */
public class GatewayTileService extends TileService {

    /** 防止重复探测：上一次还没回来就不再发新的。 */
    private volatile boolean probing;

    @Override
    public void onTileAdded() {
        super.onTileAdded();
        refresh();
    }

    @Override
    public void onStartListening() {
        super.onStartListening();
        refresh();
        // 下拉栏展开期间定时刷新：网关被拉起/杀掉时磁贴不会自己变，
        // 之前只有进页面那一刻刷一次，看到的就是过期状态。
        uiHandler().postDelayed(ticker, 3000);
        uiHandler().postDelayed(ticker, 8000);
    }

    @Override
    public void onStopListening() {
        uiHandler().removeCallbacks(ticker);
        super.onStopListening();
    }

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            refresh();
        }
    };

    @Override
    public void onClick() {
        super.onClick();
        // 点击时也要用双判据：只看进程内变量的话，磁贴跑在另一个进程时会误判
        // 「已停止」→ 用户点一下反而又去启动一个已经在跑的内核。
        final boolean inProc = GatewayService.isAlive() || GatewayService.isReady()
                || GatewayService.isStarting();
        apply(Tile.STATE_INACTIVE, inProc ? "正在停止…" : "正在启动…");
        final int webPort;
        try {
            webPort = GatewayService.webPort(this);
        } catch (Throwable t) {
            toggle(inProc);
            return;
        }
        new Thread(() -> {
            boolean up = inProc;
            if (!up) {
                try {
                    up = GatewayService.gatewayIsOursPublic(this, webPort);
                } catch (Throwable ignored) {
                }
            }
            final boolean running = up;
            uiHandler().post(() -> toggle(running));
        }, "magpie-tile-toggle").start();
        // 状态异步变化，补两次刷新
        uiHandler().postDelayed(this::refresh, 1200);
        uiHandler().postDelayed(this::refresh, 4000);
    }

    /** 真正执行启停。running=true 表示当前在跑，应当停止。 */
    private void toggle(boolean running) {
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
    }

    private android.os.Handler uiHandler() {
        return new android.os.Handler(getMainLooper());
    }

    private void refresh() {
        // 进程内状态能直接判定「在跑」就先亮起来，不必等探测。
        boolean inProc = GatewayService.isAlive() || GatewayService.isReady();
        boolean starting = GatewayService.isStarting();
        if (inProc) {
            apply(Tile.STATE_ACTIVE, "网关运行中");
            return;
        }
        if (starting) {
            apply(Tile.STATE_INACTIVE, "网关启动中");
            return;
        }
        // 进程内变量不可信（磁贴很可能跑在另一个进程）：探一次真实端口。
        probeThenApply();
    }

    /** 后台探端口，回来后更新磁贴。探测本身有超时，不会卡住。 */
    private void probeThenApply() {
        if (probing) {
            return;
        }
        probing = true;
        final int webPort;
        try {
            webPort = GatewayService.webPort(this);
        } catch (Throwable t) {
            probing = false;
            apply(Tile.STATE_INACTIVE, "网关已停止");
            return;
        }
        new Thread(() -> {
            boolean up;
            try {
                up = GatewayService.gatewayIsOursPublic(this, webPort);
            } catch (Throwable t) {
                up = false;
            }
            final boolean upf = up;
            uiHandler().post(() -> {
                probing = false;
                if (upf) {
                    apply(Tile.STATE_ACTIVE, "网关运行中");
                } else {
                    apply(Tile.STATE_INACTIVE, "网关已停止");
                }
            });
        }, "magpie-tile-probe").start();
    }

    private void apply(int state, String label) {
        Tile t = getQsTile();
        if (t == null) {
            return;
        }
        try {
            t.setState(state);
            t.setLabel(label);
            t.updateTile();
        } catch (Throwable ignored) {
        }
    }
}
