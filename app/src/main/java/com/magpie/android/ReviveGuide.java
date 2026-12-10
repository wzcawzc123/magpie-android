package com.magpie.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.widget.Toast;

/** 方案 D：把用户导到各厂商的「电池无限制 / 自启动 / 最近任务锁定」设置页。 */
final class ReviveGuide {
    private ReviveGuide() {
    }

    private static final String[][] CANDIDATES = {
            {"com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"},
            {"com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"},
            {"com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"},
            {"com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"},
            {"com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"},
            {"com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"},
            {"com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"},
            {"com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity"},
            {"com.letv.android.letvsafe", "com.letv.android.letvsafe.AutobootManageActivity"},
            {"com.asus.mobilemanager", "com.asus.mobilemanager.autostart.AutoStartActivity"},
    };

    /** 电池 → 无限制。已在白名单就提示，否则跳系统请求页。 */
    static void openBattery(Activity act) {
        try {
            PowerManager pm = (PowerManager) act.getSystemService(Activity.POWER_SERVICE);
            if (pm != null && Build.VERSION.SDK_INT >= 23
                    && pm.isIgnoringBatteryOptimizations(act.getPackageName())) {
                Toast.makeText(act, "已在电池优化白名单里", Toast.LENGTH_SHORT).show();
                return;
            }
            Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            i.setData(Uri.parse("package:" + act.getPackageName()));
            act.startActivity(i);
        } catch (Throwable t) {
            try {
                act.startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Throwable t2) {
                openAppDetails(act);
            }
        }
    }

    /** 自启动管理：按品牌跳对应页面，失败回退应用详情。 */
    static void openAutostart(Activity act) {
        for (String[] c : CANDIDATES) {
            try {
                Intent i = new Intent();
                i.setClassName(c[0], c[1]);
                if (act.getPackageManager().resolveActivity(i, 0) == null) {
                    continue;
                }
                act.startActivity(i);
                return;
            } catch (Throwable ignored) {
                // 试下一个
            }
        }
        Toast.makeText(act, "没找到本机的自启动管理页，已打开应用详情，可在权限里找「自启动」",
                Toast.LENGTH_LONG).show();
        openAppDetails(act);
    }

    /** 锁定最近任务：各系统位置不同，弹图文说明。 */
    static void showRecentsTip(Activity act) {
        try {
            new AlertDialog.Builder(act)
                    .setTitle("锁定最近任务（后台更抗清理）")
                    .setMessage("打开多任务界面（最近任务）→ 找到 Magpie 的卡片 → "
                            + "下拉或点卡片右上角菜单 → 选择「锁定」（小锁图标）。\n\n"
                            + "不同系统位置略有差异：MIUI/HyperOS 是长按卡片选锁定；"
                            + "ColorOS/OriginOS 是下拉卡片出现锁头。锁定后划不掉，后台更稳。")
                    .setPositiveButton("知道了", null)
                    .show();
        } catch (Throwable ignored) {
        }
    }

    private static void openAppDetails(Activity act) {
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            i.setData(Uri.parse("package:" + act.getPackageName()));
            act.startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(act, "打不开应用详情页", Toast.LENGTH_SHORT).show();
        }
    }
}
