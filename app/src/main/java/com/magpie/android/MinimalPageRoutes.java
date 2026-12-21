package com.magpie.android;

import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 极简模式 · 路由：网关累计统计 + 最近一次请求的路由流程、选路依据与上下文构成。
 *
 * <p>数据来自 {@code /api/gateway/trace?after=<seq>&wait=1} 长轮询（{@link TraceSource}），
 * 合并最近若干条路由，取最新的一条（处理中优先）展示。
 */
final class MinimalPageRoutes extends MinimalPage {

    private static final int MAX_ROUTES = 40;

    private final TraceSource source = new TraceSource();
    private final LinkedHashMap<Long, JSONObject> routes = new LinkedHashMap<>();
    private volatile JSONObject totals;
    private volatile String error = "";
    private boolean liveStarted;
    private boolean renderPending;
    private long lastRenderAt;

    MinimalPageRoutes(NativeHome host) {
        super(host);
    }

    @Override
    String name() {
        return "路由";
    }

    @Override
    void load() {
        ensureLive();
        host.post(() -> {
            if (content.getChildCount() == 0) {
                render();
            } else {
                scheduleRender(0);
            }
            done();
        });
    }

    @Override
    void onAttach() {
        super.onAttach();
        if (host.gatewayReady) {
            ensureLive();
        }
    }

    @Override
    void onDetach() {
        super.onDetach();
        source.stop();
        liveStarted = false;
    }

    private synchronized void ensureLive() {
        if (liveStarted) {
            return;
        }
        liveStarted = true;
        source.start(host, new TraceSource.Sink() {
            @Override
            public void onTrace(JSONArray rs, JSONObject tot) {
                host.post(() -> {
                    if (!isAttached()) {
                        return;
                    }
                    if (rs != null) {
                        for (int i = 0; i < rs.length(); i++) {
                            JSONObject r = rs.optJSONObject(i);
                            if (r == null) {
                                continue;
                            }
                            long id = r.optLong("id", 0);
                            if (id <= 0) {
                                continue;
                            }
                            routes.remove(id);
                            routes.put(id, r);
                        }
                        while (routes.size() > MAX_ROUTES) {
                            Long first = routes.keySet().iterator().next();
                            routes.remove(first);
                        }
                    }
                    if (tot != null) {
                        totals = tot;
                    }
                    error = "";
                    scheduleRender(0);
                });
            }

            @Override
            public void onError(String why) {
                host.post(() -> {
                    if (!isAttached()) {
                        return;
                    }
                    error = why == null ? "读取失败" : why;
                    scheduleRender(600);
                });
            }
        });
    }

    private void scheduleRender(long delayMs) {
        if (renderPending) {
            return;
        }
        renderPending = true;
        long now = System.currentTimeMillis();
        long wait = Math.max(delayMs, 350 - (now - lastRenderAt));
        if (wait < 0) {
            wait = 0;
        }
        host.postDelayed(() -> {
            renderPending = false;
            if (!isAttached()) {
                return;
            }
            lastRenderAt = System.currentTimeMillis();
            rebuildKeepingScroll(() -> {
                content.removeAllViews();
                build();
            });
        }, wait);
    }

    private void render() {
        content.removeAllViews();
        build();
        lastRenderAt = System.currentTimeMillis();
    }

    private void build() {
        // 页头
        String pillLabel = error.isEmpty() ? "实时" : "重连中";
        View pill = statusPill(pillLabel,
                error.isEmpty() ? cGreen() : cAmber(),
                error.isEmpty() ? cGreenSoft() : cAmberSoft(), true);
        content.addView(pageHeader("路由", "看清每一次模型选择", pill));

        JSONObject route = pickRoute();
        int active = 0;
        for (JSONObject r : routes.values()) {
            if (!NativeData.flag(r, "done")) {
                active++;
            }
        }

        // 统计
        LinearLayout statLabel = row();
        statLabel.setLayoutParams(matchWrap(8));
        statLabel.setPadding(ui.dp(2), 0, ui.dp(2), 0);
        statLabel.addView(text("网关启动以来", 12f, cSub(), false), weight(1));
        statLabel.addView(text(active > 0 ? active + " 个请求处理中" : "暂无处理中请求",
                12f, active > 0 ? cAccent() : cSub(), false));
        content.addView(statLabel);

        long req = totals == null ? routes.size() : NativeData.num(totals, "requests");
        long rerouted = totals == null ? 0 : NativeData.num(totals, "rerouted");
        long errors = totals == null ? 0 : NativeData.num(totals, "errors");
        LinearLayout stats = row();
        stats.setLayoutParams(matchWrap(12));
        stats.addView(statCell("请求", NativeData.count(req)), weight(1));
        stats.addView(statCell("改道", NativeData.count(rerouted)), weight(1));
        stats.addView(statCell("最终错误", NativeData.count(errors)), weight(1));
        content.addView(stats);

        // 当前路由卡
        LinearLayout flowCard = cardMargin(16);
        if (route == null) {
            TextView empty = text(error.isEmpty()
                            ? "正在等待请求…\n网关有调用时，这里会显示实时路由。"
                            : "暂时读不到路由：\n" + shorten(error, 120),
                    13f, cSub(), false);
            empty.setGravity(Gravity.CENTER);
            empty.setLineSpacing(ui.dp(3), 1f);
            empty.setPadding(ui.dp(8), ui.dp(26), ui.dp(8), ui.dp(26));
            flowCard.addView(empty);
            content.addView(flowCard);
            return;
        }

        flowCard.addView(flowHeader(route));
        flowCard.addView(buildFlow(route), matchWrap(12));

        content.addView(flowCard);

        // 为什么选择这个账号
        content.addView(reasonRow(route), matchWrap(12));

        // 上下文
        View ctx = contextBlock(route);
        if (ctx != null) {
            content.addView(ctx, matchWrap(20));
        }
    }

    private JSONObject pickRoute() {
        JSONObject latestDone = null;
        JSONObject latest = null;
        for (Map.Entry<Long, JSONObject> e : routes.entrySet()) {
            JSONObject r = e.getValue();
            if (r == null) {
                continue;
            }
            latest = r;
            if (!NativeData.flag(r, "done")) {
                latestDone = r;
            }
        }
        return latestDone != null ? latestDone : latest;
    }

    private View statCell(String label, String value) {
        LinearLayout c = column();
        c.addView(bigNum(value, 28f, cText()));
        TextView l = text(label, 11.5f, cSub(), false);
        LinearLayout.LayoutParams lp = wrap();
        lp.topMargin = ui.dp(3);
        c.addView(l, lp);
        return c;
    }

    private View flowHeader(JSONObject route) {
        LinearLayout head = row();
        String model = NativeData.str(route, "served", "");
        if (model.isEmpty()) {
            model = NativeData.str(route, "model", "");
        }
        LinearLayout pill = row();
        pill.setBackground(Minimal.pillStroke(ui, Minimal.card(host), cCardStroke()));
        pill.setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8));
        TextView mt = text(model, 13f, cText(), true);
        mt.setSingleLine(true);
        mt.setEllipsize(android.text.TextUtils.TruncateAt.END);
        pill.addView(mt);
        String effort = NativeData.str(route, "effort", "");
        if (!effort.isEmpty() && !"none".equals(effort)) {
            TextView et = text(" · " + effort, 12f, cSub(), false);
            pill.addView(et);
        }
        head.addView(pill, weight(1));
        TextView follow = text("自动跟随", 12.5f, cAccent(), true);
        LinearLayout.LayoutParams flp = wrap();
        flp.leftMargin = ui.dp(8);
        head.addView(follow, flp);
        return head;
    }

    private View buildFlow(JSONObject route) {
        LinearLayout box = column();
        box.setGravity(Gravity.CENTER_HORIZONTAL);

        // 来源 Agent 胶囊
        String agentId = NativeData.str(route, "agent", "");
        TextView src = text(agentName(agentId), 12.5f, cText(), true);
        src.setGravity(Gravity.CENTER);
        src.setCompoundDrawablePadding(ui.dp(6));
        try {
            src.setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_terminal, 0, 0, 0);
            if (src.getCompoundDrawables()[0] != null) {
                src.getCompoundDrawables()[0].setColorFilter(cText(),
                        android.graphics.PorterDuff.Mode.SRC_IN);
            }
        } catch (Throwable ignored) {
        }
        src.setPadding(ui.dp(12), ui.dp(6), ui.dp(12), ui.dp(6));
        src.setBackground(Minimal.pillStroke(ui, Minimal.card(host), cCardStroke()));
        box.addView(src, wrap());

        box.addView(connector(12));

        // 网关节点
        boolean done = NativeData.flag(route, "done");
        int status = NativeData.num(route, "status");
        boolean ok = done && status > 0 && status < 400;
        LinearLayout gw = column();
        gw.setGravity(Gravity.CENTER_HORIZONTAL);
        gw.setBackground(Minimal.pillStroke(ui, cAccentSoft(), cAccent()));
        gw.setPadding(ui.dp(22), ui.dp(10), ui.dp(22), ui.dp(10));
        LinearLayout gwRow = row();
        gwRow.setGravity(Gravity.CENTER);
        android.widget.ImageView bird = new android.widget.ImageView(host);
        bird.setImageResource(R.drawable.ic_magpie_mark);
        bird.setColorFilter(cAccent());
        bird.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        gwRow.addView(bird, new LinearLayout.LayoutParams(ui.dp(18), ui.dp(18)));
        TextView gwName = text("Magpie", 14f, cAccent(), true);
        LinearLayout.LayoutParams nl = wrap();
        nl.leftMargin = ui.dp(6);
        gwRow.addView(gwName, nl);
        gw.addView(gwRow);
        String stText = !done ? "正在选择并转发"
                : ok ? "已完成转发"
                : "请求失败" + (status > 0 ? " · " + status : "");
        TextView gwSub = text(stText, 11.5f, !done ? cAccent() : ok ? cSub() : cRed(), false);
        gwSub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams gslp = wrap();
        gslp.topMargin = ui.dp(3);
        gw.addView(gwSub, gslp);
        box.addView(gw, wrap());

        box.addView(connector(12));

        // 候选账号框
        JSONArray order = NativeData.arr(route, "order");
        String usedId = usedAccountId(route);
        if (order.length() > 0) {
            LinearLayout row = row();
            row.setGravity(Gravity.TOP);
            int shown = Math.min(2, order.length());
            for (int i = 0; i < shown; i++) {
                JSONObject o = NativeData.at(order, i);
                if (o == null) {
                    continue;
                }
                boolean used = usedId != null && usedId.equals(NativeData.str(o, "id", ""));
                LinearLayout boxItem = column();
                int bg = used ? cAccentSoft() : Minimal.card(host);
                int stroke = used ? cAccent() : cCardStroke();
                boxItem.setBackground(Minimal.roundStroke(ui, bg, 16f, stroke, 1f));
                boxItem.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10));
                String pname = NativeData.str(o, "name", NativeData.str(o, "provider", ""));
                TextView n = text(cap(pname), 13f, cText(), true);
                n.setSingleLine(true);
                n.setEllipsize(android.text.TextUtils.TruncateAt.END);
                boxItem.addView(n);
                String who = NativeData.str(o, "who", "");
                String sub;
                if (used) {
                    sub = (who.isEmpty() ? "" : "账号 " + shortWho(who) + " · ")
                            + (!done ? "回答中" : ok ? "已完成" : "失败");
                } else {
                    sub = who.isEmpty() ? "候选" : "账号 " + shortWho(who);
                }
                TextView s = text(sub, 11.5f, used ? cAccent() : cSub(), false);
                LinearLayout.LayoutParams slp = wrap();
                slp.topMargin = ui.dp(4);
                boxItem.addView(s, slp);
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (i == 0 && shown > 1) {
                    ilp.rightMargin = ui.dp(10);
                }
                row.addView(boxItem, ilp);
            }
            box.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        } else {
            TextView noOrder = text("没有候选账号信息", 12f, cSub(), false);
            box.addView(noOrder);
        }

        // 底部摘要
        String served = NativeData.str(route, "served", NativeData.str(route, "model", ""));
        String account = usedAccountName(route);
        StringBuilder sb = new StringBuilder();
        if (!served.isEmpty()) {
            sb.append(served);
        }
        if (!account.isEmpty()) {
            sb.append(sb.length() > 0 ? " · " : "").append(account);
        }
        sb.append(sb.length() > 0 ? " · " : "").append(routeState(route));
        int cand = order.length();
        if (cand > 0) {
            sb.append(" · ").append(cand).append(" 个候选");
        }
        TextView summary = text(sb.toString(), 11.5f, cSub(), false);
        summary.setGravity(Gravity.CENTER);
        summary.setLayoutParams(matchWrap(12));
        box.addView(summary);
        return box;
    }

    private View connector(int heightDp) {
        LinearLayout wrap = column();
        wrap.setGravity(Gravity.CENTER_HORIZONTAL);
        View line = new View(host);
        line.setBackgroundColor(cTrack());
        wrap.addView(line, new LinearLayout.LayoutParams(ui.dp(2), ui.dp(heightDp)));
        return wrap;
    }

    private String routeState(JSONObject route) {
        boolean done = NativeData.flag(route, "done");
        int status = NativeData.num(route, "status");
        if (!done) {
            return "处理中";
        }
        return status > 0 && status < 400 ? "成功" : "失败";
    }

    private String usedAccountId(JSONObject route) {
        JSONArray tries = NativeData.arr(route, "tries");
        if (tries.length() == 0) {
            return null;
        }
        for (int i = tries.length() - 1; i >= 0; i--) {
            JSONObject t = NativeData.at(tries, i);
            if (t != null) {
                String id = NativeData.str(t, "id", "");
                if (!id.isEmpty()) {
                    return id;
                }
            }
        }
        return null;
    }

    private String usedAccountName(JSONObject route) {
        String id = usedAccountId(route);
        if (id == null) {
            return "";
        }
        JSONArray order = NativeData.arr(route, "order");
        for (int i = 0; i < order.length(); i++) {
            JSONObject o = NativeData.at(order, i);
            if (o != null && id.equals(NativeData.str(o, "id", ""))) {
                String who = NativeData.str(o, "who", "");
                String name = NativeData.str(o, "name", "");
                if (!who.isEmpty()) {
                    return "账号 " + shortWho(who);
                }
                if (!name.isEmpty()) {
                    return cap(name);
                }
            }
        }
        return "";
    }

    private static String shortWho(String who) {
        if (who == null) {
            return "";
        }
        String w = who.trim();
        if (w.length() > 12) {
            return w.substring(0, 6) + "…" + w.substring(w.length() - 3);
        }
        return w;
    }

    private static String cap(String s) {
        if (s == null || s.isEmpty()) {
            return "";
        }
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static String agentName(String id) {
        if (id == null || id.isEmpty()) {
            return "未知来源";
        }
        if ("dsh".equals(id)) {
            return "DeepSeek Harness";
        }
        if ("workbuddy".equals(id)) {
            return "WorkBuddy";
        }
        return NativeData.pretty(id);
    }

    private View reasonRow(JSONObject route) {
        LinearLayout box = row();
        box.setBackground(Minimal.cardBg(ui));
        box.setPadding(ui.dp(14), ui.dp(13), ui.dp(14), ui.dp(13));

        LinearLayout iconBox = new LinearLayout(host);
        iconBox.setGravity(Gravity.CENTER);
        iconBox.setBackground(Minimal.round(ui, cAccentSoft(), 12f));
        android.widget.ImageView ic = new android.widget.ImageView(host);
        ic.setImageResource(R.drawable.ic_route);
        ic.setColorFilter(cAccent());
        iconBox.addView(ic, new LinearLayout.LayoutParams(ui.dp(19), ui.dp(19)));
        box.addView(iconBox, new LinearLayout.LayoutParams(ui.dp(38), ui.dp(38)));

        LinearLayout col = column();
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        clp.leftMargin = ui.dp(12);
        col.addView(text("为什么选择这个账号", 13.5f, cText(), true));
        TextView sub = text(reasonText(route), 11.5f, cSub(), false);
        sub.setSingleLine(true);
        sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams slp = wrap();
        slp.topMargin = ui.dp(3);
        col.addView(sub, slp);
        box.addView(col, clp);
        TextView arrow = text("›", 18f, cFaint(), false);
        box.addView(arrow);
        box.setOnClickListener(v -> showReason(route));
        return box;
    }

    private String reasonText(JSONObject route) {
        JSONObject aff = NativeData.obj(route, "affinity");
        String why = NativeData.str(aff, "why", "");
        if ("turn".equals(why)) {
            return "同一轮会话，沿用上次账号";
        }
        if ("cache".equals(why)) {
            return "命中缓存亲和，沿用上次账号";
        }
        if ("sticky".equals(why) || "session".equals(why)) {
            return "会话保持，沿用上次账号";
        }
        JSONArray order = NativeData.arr(route, "order");
        if (order.length() > 0) {
            JSONObject o = NativeData.at(order, 0);
            String routing = o == null ? "" : NativeData.str(o, "routing", "");
            if ("weight".equals(routing)) {
                return "按账号权重轮询";
            }
            if ("fill".equals(routing) || "first".equals(routing)) {
                return "按账号顺序填充";
            }
            if ("round".equals(routing) || "round_robin".equals(routing)) {
                return "按账号顺序轮询";
            }
        }
        if (!why.isEmpty()) {
            return "选路策略：" + why;
        }
        return "按当前路由组的策略选择";
    }

    private void showReason(JSONObject route) {
        if (route == null) {
            return;
        }
        final Dialog dlg = new Dialog(host);
        android.widget.FrameLayout outer = new android.widget.FrameLayout(host);
        outer.setPadding(ui.dp(18), ui.dp(18), ui.dp(18), ui.dp(24));
        LinearLayout card = column();
        card.setBackground(Minimal.cardBg(ui));
        card.setClipToOutline(true);
        card.setOutlineProvider(android.view.ViewOutlineProvider.BACKGROUND);
        card.setPadding(ui.dp(18), ui.dp(18), ui.dp(18), ui.dp(16));
        card.addView(text("选路依据", 18f, cText(), true));

        ScrollView sc = new ScrollView(host);
        sc.setVerticalScrollBarEnabled(false);
        LinearLayout body = column();
        body.setPadding(0, ui.dp(10), 0, 0);
        detailRow(body, "模型", NativeData.str(route, "model", "—"));
        detailRow(body, "实际模型", NativeData.str(route, "served", "—"));
        detailRow(body, "来源", agentName(NativeData.str(route, "agent", "")));
        detailRow(body, "策略", reasonText(route));
        JSONObject aff = NativeData.obj(route, "affinity");
        if (aff != null) {
            String mode = NativeData.str(aff, "mode", "");
            if (!mode.isEmpty()) {
                detailRow(body, "亲和模式", mode);
            }
            String last = NativeData.str(aff, "last", "");
            if (!last.isEmpty()) {
                detailRow(body, "上次账号", last);
            }
            if (aff.has("turn")) {
                detailRow(body, "会话轮次", String.valueOf(NativeData.num(aff, "turn")));
            }
        }
        JSONArray order = NativeData.arr(route, "order");
        if (order.length() > 0) {
            LinearLayout c = column();
            c.setLayoutParams(matchWrap(12));
            c.addView(text("候选账号", 12.5f, cSub(), true));
            for (int i = 0; i < order.length() && i < 8; i++) {
                JSONObject o = NativeData.at(order, i);
                if (o == null) {
                    continue;
                }
                LinearLayout r = row();
                r.setLayoutParams(matchWrap(6));
                String n = NativeData.str(o, "name", "");
                String who = NativeData.str(o, "who", "");
                String routing = NativeData.str(o, "routing", "");
                String line = (i + 1) + ". " + cap(n)
                        + (who.isEmpty() ? "" : " · " + shortWho(who))
                        + (routing.isEmpty() ? "" : " · " + routing);
                r.addView(text(line, 12.5f, cText(), false), weight(1));
                c.addView(r);
            }
            body.addView(c);
        }
        JSONArray tries = NativeData.arr(route, "tries");
        if (tries.length() > 0) {
            LinearLayout c = column();
            c.setLayoutParams(matchWrap(12));
            c.addView(text("尝试记录", 12.5f, cSub(), true));
            for (int i = 0; i < tries.length(); i++) {
                JSONObject t = NativeData.at(tries, i);
                if (t == null) {
                    continue;
                }
                int st = NativeData.num(t, "status");
                long ms = (long) NativeData.dec(t, "ms");
                String line = NativeData.str(t, "id", "?")
                        + " · " + (st > 0 ? String.valueOf(st) : "进行中")
                        + (ms > 0 ? " · " + NativeData.ms(ms) : "");
                TextView tv = text(line, 12.5f, st >= 400 ? cRed() : cText(), false);
                tv.setLayoutParams(matchWrap(6));
                c.addView(tv);
            }
            body.addView(c);
        }
        int maxH = Math.round(host.getResources().getDisplayMetrics().heightPixels * 0.56f);
        int wantH = ui.dp(18) + body.getChildCount() * ui.dp(30);
        sc.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.min(maxH, Math.max(ui.dp(80), wantH))));
        sc.addView(body, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(sc);

        TextView close = text("关闭", 13.5f, cAccent(), true);
        close.setGravity(Gravity.CENTER);
        close.setBackground(Minimal.pill(ui, cAccentSoft()));
        close.setPadding(0, ui.dp(11), 0, ui.dp(11));
        close.setOnClickListener(v -> dlg.dismiss());
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = ui.dp(14);
        card.addView(close, clp);

        outer.addView(card, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        dlg.setContentView(outer);
        try {
            Window w = dlg.getWindow();
            if (w != null) {
                w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                w.setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                        WindowManager.LayoutParams.WRAP_CONTENT);
                w.setGravity(Gravity.CENTER);
            }
        } catch (Throwable ignored) {
        }
        dlg.show();
    }

    private void detailRow(LinearLayout parent, String k, String v) {
        LinearLayout r = row();
        r.setLayoutParams(matchWrap(8));
        r.setGravity(Gravity.TOP);
        r.addView(text(k, 12.5f, cSub(), false),
                new LinearLayout.LayoutParams(ui.dp(78), ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView vt = text(v == null || v.isEmpty() ? "—" : v, 12.5f, cText(), false);
        vt.setLineSpacing(ui.dp(2), 1f);
        r.addView(vt, weight(1));
        parent.addView(r);
    }

    /** 最近请求的上下文构成（prompt.tokens / parts）。 */
    private View contextBlock(JSONObject route) {
        JSONObject prompt = NativeData.obj(route, "prompt");
        if (prompt == null) {
            return null;
        }
        long tokens = NativeData.lng(prompt, "tokens");
        if (tokens <= 0) {
            return null;
        }
        JSONArray parts = NativeData.arr(prompt, "parts");
        if (parts.length() == 0) {
            return null;
        }
        long tools = 0, results = 0, chat = 0, files = 0, other = 0;
        for (int i = 0; i < parts.length(); i++) {
            JSONObject p = NativeData.at(parts, i);
            if (p == null) {
                continue;
            }
            String kind = NativeData.str(p, "kind", "");
            long t = NativeData.lng(p, "tokens");
            switch (kind) {
                case "results":
                    results += t;
                    break;
                case "tools":
                    tools += t;
                    break;
                case "chat":
                case "system":
                case "messages":
                    chat += t;
                    break;
                case "files":
                case "skills":
                case "memory":
                    files += t;
                    break;
                default:
                    other += t;
                    break;
            }
        }
        long sum = tools + results + chat + files + other;
        if (sum <= 0) {
            return null;
        }
        LinearLayout box = column();
        LinearLayout head = row();
        head.addView(text("最近请求的上下文", 13.5f, cText(), true), weight(1));
        head.addView(text(NativeData.tokens(tokens) + " token", 12.5f, cText(), true));
        box.addView(head);

        LinearLayout bar = new LinearLayout(host);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackground(Minimal.pill(ui, cTrack()));
        bar.setClipToOutline(true);
        LinearLayout.LayoutParams blp = matchWrap(10);
        int h = ui.dp(8);
        int[] colors = {cAccent(), Minimal.accentAlt(host), cAccentSoft(), cSub(), cTrack()};
        long[] vals = {tools, results, chat, files, other};
        for (int i = 0; i < vals.length; i++) {
            if (vals[i] <= 0) {
                continue;
            }
            View seg = new View(host);
            seg.setBackgroundColor(colors[i]);
            bar.addView(seg, new LinearLayout.LayoutParams(0, h, vals[i]));
        }
        box.addView(bar, blp);

        LinearLayout legend = row();
        legend.setLayoutParams(matchWrap(8));
        StringBuilder sb = new StringBuilder();
        if (results > 0) {
            sb.append("工具结果 ").append(pct(results, sum));
        }
        if (chat > 0) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append("会话 ").append(pct(chat, sum));
        }
        if (tools > 0) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append("工具定义 ").append(pct(tools, sum));
        }
        if (files > 0) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append("文件/技能 ").append(pct(files, sum));
        }
        legend.addView(text(sb.toString(), 11.5f, cSub(), false), weight(1));
        int turns = NativeData.num(prompt, "turns");
        if (turns > 0) {
            legend.addView(text(turns + " 轮", 11.5f, cFaint(), false));
        }
        box.addView(legend);
        return box;
    }

    private static String pct(long part, long sum) {
        if (sum <= 0) {
            return "0%";
        }
        return String.format(Locale.US, "%.1f%%", part * 100.0 / sum);
    }

    private static String shorten(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }
}
