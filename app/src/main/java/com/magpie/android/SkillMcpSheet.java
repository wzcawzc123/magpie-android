package com.magpie.android;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/**
 * 设置 → MCP 技能服务：开关、本机/局域网地址、支持的工具、连接用法与测试说明。
 */
final class SkillMcpSheet {

    private SkillMcpSheet() {
    }

    static void show(final Activity act, final Ui ui) {
        // 打开面板时按当前「允许局域网访问」状态同步监听地址
        try {
            SkillMcp.sync(act);
        } catch (Throwable ignored) {
        }
        final Dialog dlg = new Dialog(act);
        LinearLayout root = ui.column();
        root.setBackground(ui.dialogBg());
        root.setPadding(ui.dp(20), ui.dp(18), ui.dp(20), ui.dp(16));

        root.addView(ui.text("MCP 技能服务", Ui.SP_SUBTITLE, M3.ON_SURFACE, true));
        TextView sub = ui.text(
                "把资源库里的技能开放为 MCP 工具：支持 MCP 的 Agent 连上本机或同一局域网后，"
                        + "可按需列出、读取技能，不需要复制技能文件，也不会每轮把全部技能塞进请求。",
                Ui.SP_BODY, M3.ON_SURFACE_VARIANT, false);
        sub.setLineSpacing(ui.dp(2), 1f);
        root.addView(sub, ui.matchWrap(8));

        ScrollView sc = new ScrollView(act);
        sc.setVerticalScrollBarEnabled(false);
        final LinearLayout body = ui.column();
        final List<String>[] ips = new List[]{null};
        final Runnable[] rebuilt = new Runnable[1];
        rebuilt[0] = () -> buildBody(act, ui, body, ips[0]);
        rebuilt[0].run();
        sc.addView(body, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        int maxH = Math.round(act.getResources().getDisplayMetrics().heightPixels * 0.58f);
        root.addView(sc, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, maxH));

        TextView close = ui.text("关闭", Ui.SP_TITLE, M3.ON_SURFACE, true);
        close.setGravity(Gravity.CENTER);
        close.setBackground(Dlg.primaryGradient(ui, 14f));
        close.setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14));
        Motion.press(close);
        close.setOnClickListener(v -> dlg.dismiss());
        root.addView(close, ui.matchWrap(14));

        dlg.setContentView(root);
        try {
            Window w = dlg.getWindow();
            if (w != null) {
                w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                int width = (int) (act.getResources().getDisplayMetrics().widthPixels * 0.92f);
                w.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
                w.setGravity(Gravity.CENTER);
            }
        } catch (Throwable ignored) {
        }
        dlg.show();

        LanInfo.localIpsAsync(list -> {
            ips[0] = list;
            if (body.getParent() != null) {
                rebuilt[0].run();
            }
        });
    }

    private static void buildBody(final Activity act, final Ui ui, final LinearLayout body,
                                  final List<String> lanIps) {
        body.removeAllViews();
        body.setPadding(0, ui.dp(12), 0, ui.dp(4));
        final boolean on = Prefs.skillMcpEnabled(act);
        final boolean running = SkillMcp.isRunning();

        // ---- 开关 ----
        LinearLayout swCard = Dlg.infoCard(ui);
        LinearLayout swRow = ui.row();
        swRow.setPadding(ui.dp(14), ui.dp(12), ui.dp(12), ui.dp(12));
        LinearLayout swCol = ui.column();
        swCol.addView(ui.text("启用 MCP 技能服务", Ui.SP_TITLE, M3.ON_SURFACE, true));
        TextView swSub = ui.text("默认只监听本机 127.0.0.1；开启「允许局域网访问」后同时监听局域网",
                Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
        swSub.setLineSpacing(ui.dp(2), 1f);
        swCol.addView(swSub, ui.matchWrap(3));
        swRow.addView(swCol, weight1());
        Toggle sw = ui.toggle(on);
        sw.setOnCheckedChangeListener((buttonView, checked) -> {
            if (checked == Prefs.skillMcpEnabled(act)) {
                return;
            }
            Prefs.setSkillMcpEnabled(act, checked);
            if (checked) {
                boolean ok = SkillMcp.start(act);
                if (!ok) {
                    Toast.makeText(act, "启动失败：" + SkillMcp.lastError(), Toast.LENGTH_SHORT).show();
                }
            } else {
                SkillMcp.stop();
            }
            body.post(() -> buildBody(act, ui, body, lanIps));
        });
        LinearLayout.LayoutParams swlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        swlp.leftMargin = ui.dp(10);
        swRow.addView(sw, swlp);
        swCard.addView(swRow);
        body.addView(swCard, ui.matchWrap());

        // ---- 运行状态 / 地址 ----
        if (!on) {
            TextView hint = ui.text("当前未启用。打开开关后，Agent 才能通过 MCP 地址读取技能。",
                    Ui.SP_BODY, M3.ON_SURFACE_VARIANT, false);
            hint.setLineSpacing(ui.dp(3), 1f);
            hint.setLayoutParams(ui.matchWrap(12));
            body.addView(hint);
            TextView note = ui.text("说明：Agent 需要支持 MCP（Streamable HTTP）才会使用；"
                            + "如果 Agent 自带原生技能系统，直接把技能放进它的技能目录也可以。",
                    Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
            note.setLineSpacing(ui.dp(2), 1f);
            note.setLayoutParams(ui.matchWrap(10));
            body.addView(note);
            return;
        }
        if (!running) {
            TextView err = ui.text("服务未启动：" + SkillMcp.lastError(),
                    Ui.SP_BODY, M3.ERROR, false);
            err.setLineSpacing(ui.dp(2), 1f);
            err.setLayoutParams(ui.matchWrap(12));
            body.addView(err);
            return;
        }

        final String url = SkillMcp.url(act);
        final boolean lanOn = Prefs.lan(act);
        LinearLayout card = Dlg.infoCard(ui);
        card.addView(addressRow(act, ui, "本机地址（127.0.0.1）", url));

        if (lanOn) {
            Dlg.addDivider(card, ui);
            if (lanIps != null && !lanIps.isEmpty()) {
                int shown = Math.min(3, lanIps.size());
                for (int i = 0; i < shown; i++) {
                    String ip = lanIps.get(i);
                    if (i > 0) {
                        Dlg.addDivider(card, ui);
                    }
                    card.addView(addressRow(act, ui,
                            "局域网地址（" + ip + "）", SkillMcp.urlFor(act, ip)));
                }
            } else {
                LinearLayout col = ui.column();
                col.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12));
                col.addView(ui.text("局域网地址", Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false));
                TextView t = ui.text("没找到局域网 IP（请确认手机已连接 Wi-Fi / 热点）",
                        Ui.SP_BODY, M3.ON_SURFACE_VARIANT, false);
                col.addView(t, ui.matchWrap(4));
                card.addView(col);
            }
        }
        Dlg.addDivider(card, ui);
        card.addView(infoLine(ui, "技能数量",
                SkillMcp.skillCount(act) + " 个（来自资源库 library/skills）"));
        Dlg.addDivider(card, ui);
        card.addView(infoLine(ui, "提供工具",
                "Magpie_skill_list · Magpie_skill_get · Magpie_skill_file"));
        body.addView(card, ui.matchWrap(12));

        if (!lanOn) {
            TextView lanHint = ui.text(
                    "当前只监听本机 127.0.0.1。要让同一 Wi-Fi 下的其它设备用，请到 设置 → 网关 打开「允许局域网访问」。",
                    Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
            lanHint.setLineSpacing(ui.dp(2), 1f);
            lanHint.setLayoutParams(ui.matchWrap(10));
            body.addView(lanHint);
        }

        TextView usage = ui.text(
                "用法：在 Agent 的 MCP 设置里添加 HTTP / Streamable HTTP 服务器，地址粘贴上面的地址。\n"
                        + "• Agent 先调用 Magpie_skill_list 查看可用技能（可按关键词过滤）\n"
                        + "• 选中后再用 Magpie_skill_get 读取该技能的完整 SKILL.md，按说明执行\n"
                        + "• 需要技能附件或脚本时用 Magpie_skill_file 读取\n"
                        + "• 不会每轮请求都注入全部技能：只有工具定义常驻，技能内容按需读取",
                Ui.SP_BODY, M3.ON_SURFACE_VARIANT, false);
        usage.setLineSpacing(ui.dp(3), 1f);
        usage.setLayoutParams(ui.matchWrap(12));
        body.addView(usage);

        final String testBody =
                "1. 在 Agent 里问「调用 Magpie_skill_list 看看有哪些技能」，应返回技能清单；\n"
                        + "2. 再问「用 animate 技能做一个按钮回弹动画」，应自动调用 Magpie_skill_get 读取 SKILL.md 并按它执行；\n"
                        + "3. 或直接 POST 到上面的地址：{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\",\"params\":{}}，应返回 3 个工具。";
        final String testText = "测试方法：\n" + testBody;
        LinearLayout testHead = ui.row();
        testHead.setGravity(Gravity.CENTER_VERTICAL);
        testHead.addView(ui.text("测试方法（长按可选）", Ui.SP_BODY, M3.ON_SURFACE_VARIANT, true), weight1());
        TextView testCopy = ui.pill("复制", M3.PRIMARY_CONTAINER, M3.ON_PRIMARY_CONTAINER);
        testCopy.setPadding(ui.dp(12), ui.dp(6), ui.dp(12), ui.dp(6));
        testCopy.setGravity(Gravity.CENTER);
        Motion.press(testCopy);
        testCopy.setOnClickListener(v -> {
            Clip.plain(act, "Magpie MCP 测试方法", testText);
            Toast.makeText(act, "已复制测试方法", Toast.LENGTH_SHORT).show();
        });
        testHead.addView(testCopy);
        testHead.setLayoutParams(ui.matchWrap(12));
        body.addView(testHead);
        TextView test = ui.text(testBody, Ui.SP_BODY, M3.ON_SURFACE_VARIANT, false);
        test.setTextIsSelectable(true);
        test.setLineSpacing(ui.dp(3), 1f);
        test.setLayoutParams(ui.matchWrap(10));
        body.addView(test);

        TextView example = ui.text(
                "客户端示例：Claude Code 可执行\n"
                        + "claude mcp add --transport http Magpie-skills \"" + (lanOn && lanIps != null && !lanIps.isEmpty()
                        ? SkillMcp.urlFor(act, lanIps.get(0)) : url) + "\"\n"
                        + "DSH / Codex 等支持 MCP 的客户端：添加 Streamable HTTP 服务器，URL 填对应地址。",
                Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
        example.setLineSpacing(ui.dp(2), 1f);
        example.setLayoutParams(ui.matchWrap(10));
        body.addView(example);

        TextView safety = ui.text(
                "安全：默认只监听 127.0.0.1；开启「允许局域网访问」后监听 0.0.0.0 并在上面列出局域网地址（HTTP 明文、带随机 token）。"
                        + "只读资源库技能目录，关闭开关即停止端口。",
                Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
        safety.setLineSpacing(ui.dp(2), 1f);
        safety.setLayoutParams(ui.matchWrap(10));
        body.addView(safety);
    }

    private static LinearLayout addressRow(Activity act, Ui ui, String label, String url) {
        LinearLayout row = ui.row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(ui.dp(14), ui.dp(12), ui.dp(12), ui.dp(12));
        LinearLayout col = ui.column();
        col.addView(ui.text(label, Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false));
        TextView urlTv = ui.text(url, Ui.SP_BODY, M3.ON_SURFACE, false);
        urlTv.setTypeface(Typeface.MONOSPACE);
        urlTv.setTextIsSelectable(true);
        urlTv.setLineSpacing(ui.dp(2), 1f);
        col.addView(urlTv, ui.matchWrap(4));
        row.addView(col, weight1());
        TextView copy = ui.pill("复制", M3.PRIMARY_CONTAINER, M3.ON_PRIMARY_CONTAINER);
        copy.setPadding(ui.dp(14), ui.dp(8), ui.dp(14), ui.dp(8));
        copy.setGravity(Gravity.CENTER);
        Motion.press(copy);
        copy.setOnClickListener(v -> copyUrl(act, url));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.leftMargin = ui.dp(10);
        row.addView(copy, clp);
        return row;
    }

    private static LinearLayout.LayoutParams weight1() {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    }

    private static View infoLine(Ui ui, String label, String value) {
        LinearLayout col = ui.column();
        col.setPadding(ui.dp(14), ui.dp(11), ui.dp(14), ui.dp(11));
        col.addView(ui.text(label, Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false));
        TextView v = ui.text(value, Ui.SP_BODY, M3.ON_SURFACE, false);
        v.setLineSpacing(ui.dp(2), 1f);
        col.addView(v, ui.matchWrap(3));
        return col;
    }

    private static void copyUrl(Activity act, String url) {
        try {
            Clip.sensitive(act, "Magpie MCP", url);
        } catch (Throwable ignored) {
            ClipboardManager cm = (ClipboardManager) act.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("Magpie MCP", url));
            }
        }
        Toast.makeText(act, "已复制 MCP 服务地址", Toast.LENGTH_SHORT).show();
    }
}
