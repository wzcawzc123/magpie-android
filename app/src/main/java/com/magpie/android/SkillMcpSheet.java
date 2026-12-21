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

/**
 * 设置 → MCP 技能服务：开关、本机地址、支持的工具与连接说明。
 */
final class SkillMcpSheet {

    private SkillMcpSheet() {
    }

    static void show(final Activity act, final Ui ui) {
        final Dialog dlg = new Dialog(act);
        LinearLayout root = ui.column();
        root.setBackground(ui.dialogBg());
        root.setPadding(ui.dp(20), ui.dp(18), ui.dp(20), ui.dp(16));

        root.addView(ui.text("MCP 技能服务", Ui.SP_SUBTITLE, M3.ON_SURFACE, true));
        TextView sub = ui.text(
                "把资源库里的技能开放为 MCP 工具：支持 MCP 的 Agent 连上本机后可按需列出、读取技能，"
                        + "不需要复制技能文件，也不会每轮把全部技能塞进请求。",
                Ui.SP_BODY, M3.ON_SURFACE_VARIANT, false);
        sub.setLineSpacing(ui.dp(2), 1f);
        root.addView(sub, ui.matchWrap(8));

        ScrollView sc = new ScrollView(act);
        sc.setVerticalScrollBarEnabled(false);
        LinearLayout body = ui.column();
        buildBody(act, ui, body);
        sc.addView(body, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        int maxH = Math.round(act.getResources().getDisplayMetrics().heightPixels * 0.56f);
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
        // 让后续 buildBody 能更新滚动区
        sc.setTag(body);
    }

    private static void buildBody(final Activity act, final Ui ui, final LinearLayout body) {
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
        TextView swSub = ui.text("只监听本机 127.0.0.1，只读技能目录；开启后立即生效",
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
            body.post(() -> buildBody(act, ui, body));
        });
        LinearLayout.LayoutParams swlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        swlp.leftMargin = ui.dp(10);
        swRow.addView(sw, swlp);
        swCard.addView(swRow);
        body.addView(swCard, ui.matchWrap());

        // ---- 运行状态 / 地址 ----
        if (!on) {
            TextView hint = ui.text("当前未启用。打开开关后，Agent 才能通过本机 MCP 地址读取技能。",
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
        LinearLayout card = Dlg.infoCard(ui);

        // URL 行：可换行显示完整地址 + 复制
        LinearLayout urlRow = ui.row();
        urlRow.setGravity(Gravity.CENTER_VERTICAL);
        urlRow.setPadding(ui.dp(14), ui.dp(12), ui.dp(12), ui.dp(12));
        LinearLayout urlCol = ui.column();
        urlCol.addView(ui.text("服务地址（MCP 端点）", Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false));
        TextView urlTv = ui.text(url, Ui.SP_BODY, M3.ON_SURFACE, false);
        urlTv.setTypeface(Typeface.MONOSPACE);
        urlTv.setTextIsSelectable(true);
        urlTv.setLineSpacing(ui.dp(2), 1f);
        urlCol.addView(urlTv, ui.matchWrap(4));
        urlRow.addView(urlCol, weight1());
        TextView copy = ui.pill("复制", M3.PRIMARY_CONTAINER, M3.ON_PRIMARY_CONTAINER);
        copy.setPadding(ui.dp(14), ui.dp(8), ui.dp(14), ui.dp(8));
        copy.setGravity(Gravity.CENTER);
        Motion.press(copy);
        copy.setOnClickListener(v -> copyUrl(act, url));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.leftMargin = ui.dp(10);
        urlRow.addView(copy, clp);
        card.addView(urlRow);

        Dlg.addDivider(card, ui);
        card.addView(infoLine(ui, "技能数量",
                SkillMcp.skillCount(act) + " 个（来自资源库 library/skills）"));
        Dlg.addDivider(card, ui);
        card.addView(infoLine(ui, "提供工具",
                "上游服务_skill_list · 上游服务_skill_get · 上游服务_skill_file"));
        body.addView(card, ui.matchWrap(12));

        TextView usage = ui.text(
                "用法：在 Agent 的 MCP 设置里添加 HTTP / Streamable HTTP 服务器，地址粘贴上面这条。\n"
                        + "• Agent 先调用 上游服务_skill_list 查看可用技能（可按关键词过滤）\n"
                        + "• 选中后再用 上游服务_skill_get 读取该技能的完整 SKILL.md，按说明执行\n"
                        + "• 需要技能附件或脚本时用 上游服务_skill_file 读取\n"
                        + "• 不会每轮请求都注入全部技能：只有工具定义常驻，技能内容按需读取",
                Ui.SP_BODY, M3.ON_SURFACE_VARIANT, false);
        usage.setLineSpacing(ui.dp(3), 1f);
        usage.setLayoutParams(ui.matchWrap(12));
        body.addView(usage);

        TextView example = ui.text(
                "客户端示例：Claude Code 可执行\n"
                        + "claude mcp add --transport http 上游服务-skills \"" + url + "\"\n"
                        + "DSH / Codex 等支持 MCP 的客户端：添加 Streamable HTTP 服务器，URL 填上面地址。",
                Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
        example.setLineSpacing(ui.dp(2), 1f);
        example.setLayoutParams(ui.matchWrap(10));
        body.addView(example);

        TextView safety = ui.text(
                "安全：只绑定 127.0.0.1，地址里的 token 随机生成；只读资源库技能目录，停止开关即关闭端口。",
                Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
        safety.setLineSpacing(ui.dp(2), 1f);
        safety.setLayoutParams(ui.matchWrap(10));
        body.addView(safety);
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
