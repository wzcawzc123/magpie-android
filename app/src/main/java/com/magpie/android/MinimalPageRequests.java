package com.magpie.android;

import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 极简模式 · 请求：搜索、状态筛选、最近请求列表与明细弹层。
 */
final class MinimalPageRequests extends MinimalPage {

    private static final int LIMIT = 100;
    private String query = "";
    private String filter = "all";
    private JSONArray rows = new JSONArray();
    private int total = 0;
    private LinearLayout listBox;
    private TextView countText;

    MinimalPageRequests(NativeHome host) {
        super(host);
    }

    @Override
    String name() {
        return "请求";
    }

    @Override
    void savePageState(android.os.Bundle out) {
        out.putString("query", query);
        out.putString("filter", filter);
    }

    @Override
    void restorePageState(android.os.Bundle in) {
        String q = in.getString("query");
        if (q != null) {
            query = q;
        }
        String f = in.getString("filter");
        if (f != null) {
            filter = f;
        }
    }

    @Override
    void load() {
        MagpieApi.Result r = MagpieApi.requests(host, "today", LIMIT, MagpieApi.READ_MS);
        JSONObject o = r.ok() ? r.json() : null;
        if (o == null) {
            final String why = r.why();
            host.post(() -> {
                failed(why);
                done();
            });
            return;
        }
        final JSONArray rs = NativeData.arr(o, "rows");
        final int tot = NativeData.num(o, "total");
        host.post(() -> {
            rows = rs;
            total = tot;
            render();
            done();
        });
    }

    private void render() {
        content.removeAllViews();
        View pill = statusPill("实时", cGreen(), cGreenSoft(), true);
        content.addView(pageHeader("请求", "从一次调用，看到完整经过", pill));

        // 搜索框
        LinearLayout search = row();
        search.setBackground(Minimal.pillStroke(ui, Minimal.card(host), Minimal.cardStroke(host)));
        search.setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10));
        android.widget.ImageView ic = new android.widget.ImageView(host);
        ic.setImageResource(R.drawable.ic_file_search);
        ic.setColorFilter(cSub());
        search.addView(ic, new LinearLayout.LayoutParams(ui.dp(19), ui.dp(19)));

        EditText et = new EditText(host);
        et.setBackground(null);
        et.setHint("搜索模型、Agent 或路由组");
        et.setHintTextColor(cFaint());
        et.setTextColor(cText());
        et.setTextSize(TypedValue.COMPLEX_UNIT_PX, ui.spPx(13.5f));
        et.setSingleLine(true);
        et.setIncludeFontPadding(false);
        et.setPadding(ui.dp(8), 0, 0, 0);
        et.setText(query);
        et.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                query = s == null ? "" : s.toString();
                fillList();
            }
        });
        LinearLayout.LayoutParams etlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        search.addView(et, etlp);
        content.addView(search, matchWrap(6));

        // 筛选胶囊
        LinearLayout filters = row();
        filters.setLayoutParams(matchWrap(12));
        String[] keys = {"all", "reroute", "error", "cancel"};
        String[] names = {"全部", "改道", "错误", "取消"};
        for (int i = 0; i < keys.length; i++) {
            final String key = keys[i];
            boolean on = key.equals(filter);
            TextView chip = text(names[i], 12f, on ? cAccent() : cSub(), on);
            chip.setPadding(ui.dp(14), ui.dp(7), ui.dp(14), ui.dp(7));
            chip.setBackground(on
                    ? Minimal.pillStroke(ui, cAccentSoft(), cAccentSoft())
                    : Minimal.pillStroke(ui, Minimal.card(host), Minimal.cardStroke(host)));
            LinearLayout.LayoutParams lp = wrap();
            if (i > 0) {
                lp.leftMargin = ui.dp(8);
            }
            chip.setOnClickListener(v -> {
                if (key.equals(filter)) {
                    return;
                }
                filter = key;
                render();
            });
            filters.addView(chip, lp);
        }
        content.addView(filters);

        // 列表头
        LinearLayout head = row();
        head.setLayoutParams(matchWrap(16));
        head.setPadding(ui.dp(2), 0, ui.dp(2), 0);
        head.addView(text("最近请求", 14.5f, cText(), true), weight(1));
        countText = text("", 11.5f, cSub(), false);
        head.addView(countText);
        content.addView(head);

        listBox = column();
        listBox.setBackground(Minimal.cardBg(ui));
        listBox.setClipToOutline(true);
        listBox.setOutlineProvider(android.view.ViewOutlineProvider.BACKGROUND);
        content.addView(listBox, matchWrap(8));
        fillList();
    }

    private void fillList() {
        if (listBox == null) {
            return;
        }
        listBox.removeAllViews();
        List<JSONObject> out = new ArrayList<>();
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        for (int i = 0; i < rows.length(); i++) {
            JSONObject r = NativeData.at(rows, i);
            if (r == null) {
                continue;
            }
            if (!matchesFilter(r)) {
                continue;
            }
            if (!q.isEmpty() && !matchesQuery(r, q)) {
                continue;
            }
            out.add(r);
        }
        if (countText != null) {
            boolean plain = q.isEmpty() && "all".equals(filter);
            countText.setText(plain ? "共 " + total + " 条 · 显示最近 " + out.size() + " 条"
                    : "匹配 " + out.size() + " 条");
        }
        if (out.isEmpty()) {
            String msg = rows.length() == 0 ? "今天还没有请求。"
                    : (q.isEmpty() && "all".equals(filter) ? "没有可显示的请求。" : "没有匹配的请求。");
            TextView empty = text(msg, 12.5f, cSub(), false);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(ui.dp(16), ui.dp(30), ui.dp(16), ui.dp(30));
            listBox.addView(empty);
            return;
        }
        for (int i = 0; i < out.size(); i++) {
            if (i > 0) {
                View d = divider();
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, ui.dp(0.7f)));
                dlp.leftMargin = ui.dp(16);
                dlp.rightMargin = ui.dp(16);
                listBox.addView(d, dlp);
            }
            listBox.addView(requestRow(out.get(i)));
        }
    }

    private boolean matchesFilter(JSONObject r) {
        String kind = filterKind(r);
        switch (filter) {
            case "reroute":
                return NativeData.num(r, "tries") >= 2 || r.has("retried_ms");
            case "error":
                return "red".equals(kind);
            case "cancel":
                return "gray".equals(kind);
            default:
                return true;
        }
    }

    private String filterKind(JSONObject r) {
        return MinimalPageOverview.requestStatus(r)[1];
    }

    private boolean matchesQuery(JSONObject r, String q) {
        String[] keys = {"model", "served", "req", "agentName", "agent", "providerName",
                "provider", "route_id", "rid", "ep", "session"};
        for (String k : keys) {
            String v = NativeData.str(r, k, "");
            if (!v.isEmpty() && v.toLowerCase(Locale.ROOT).contains(q)) {
                return true;
            }
        }
        return false;
    }

    private View requestRow(JSONObject r) {
        LinearLayout box = column();
        box.setPadding(ui.dp(16), ui.dp(13), ui.dp(16), ui.dp(13));
        String model = NativeData.str(r, "model", "");
        if (model.isEmpty()) {
            model = NativeData.str(r, "served", "");
        }
        if (model.isEmpty()) {
            String ep = NativeData.str(r, "ep", "");
            model = ep.isEmpty() ? "请求" : ep;
        }
        LinearLayout top = row();
        TextView name = text(model, 14.5f, cText(), true);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        top.addView(name, weight(1));
        String[] st = MinimalPageOverview.requestStatus(r);
        top.addView(statusPill(st[0], statusFg(st[1]), statusBg(st[1]), false));
        box.addView(top);

        String agent = NativeData.str(r, "agentName", NativeData.str(r, "agent", ""));
        String provider = NativeData.str(r, "providerName", NativeData.str(r, "provider", ""));
        String sub = MinimalPageOverview.join(" · ", agent, provider);
        if (sub.isEmpty()) {
            sub = NativeData.str(r, "ep", "");
        }
        TextView stTv = text(sub, 12f, cSub(), false);
        stTv.setSingleLine(true);
        stTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams stlp = matchWrap(4);
        box.addView(stTv, stlp);

        LinearLayout bottom = row();
        bottom.setLayoutParams(matchWrap(5));
        long ttft = (long) NativeData.dec(r, "ttft_ms");
        if (ttft <= 0) {
            ttft = (long) NativeData.dec(r, "ttft");
        }
        long ms = (long) NativeData.dec(r, "ms");
        long tok = NativeData.lng(r, "in") + NativeData.lng(r, "out")
                + NativeData.lng(r, "cache_read") + NativeData.lng(r, "cache_write");
        StringBuilder sb = new StringBuilder();
        sb.append("首响 ").append(ttft > 0 ? NativeData.ms(ttft) : "—");
        sb.append(" · 耗时 ").append(ms > 0 ? NativeData.ms(ms) : "—");
        sb.append(" · ").append(tok > 0 ? NativeData.tokens(tok) + " token" : "0 token");
        TextView left = text(sb.toString(), 11.5f, cSub(), false);
        left.setSingleLine(true);
        left.setEllipsize(android.text.TextUtils.TruncateAt.END);
        bottom.addView(left, weight(1));
        TextView time = text(clockSec(NativeData.str(r, "t", "")), 11.5f, cFaint(), false);
        LinearLayout.LayoutParams tlp = wrap();
        tlp.leftMargin = ui.dp(8);
        bottom.addView(time, tlp);
        box.addView(bottom);

        box.setOnClickListener(v -> showDetail(r));
        return box;
    }

    private int statusFg(String kind) {
        switch (kind) {
            case "green": return cGreen();
            case "red": return cRed();
            case "accent": return cAccent();
            default: return cSub();
        }
    }

    private int statusBg(String kind) {
        switch (kind) {
            case "green": return cGreenSoft();
            case "red": return cRedSoft();
            case "accent": return cAccentSoft();
            default: return cTrack();
        }
    }

    private static String clockSec(String iso) {
        long at = NativeData.parseTime(iso);
        if (at <= 0) {
            return "";
        }
        try {
            return new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date(at));
        } catch (Throwable t) {
            return NativeData.clock(iso);
        }
    }

    private void showDetail(JSONObject r) {
        if (r == null) {
            return;
        }
        final Dialog dlg = new Dialog(host);
        FrameLayoutWrap outer = new FrameLayoutWrap(host);
        outer.setPadding(ui.dp(18), ui.dp(18), ui.dp(18), ui.dp(24));

        LinearLayout card = column();
        card.setBackground(Minimal.cardBg(ui));
        card.setClipToOutline(true);
        card.setOutlineProvider(android.view.ViewOutlineProvider.BACKGROUND);
        card.setPadding(ui.dp(18), ui.dp(18), ui.dp(18), ui.dp(16));

        String model = NativeData.str(r, "model", NativeData.str(r, "ep", "请求明细"));
        LinearLayout top = row();
        TextView title = text(model, 18f, cText(), true);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        top.addView(title, weight(1));
        String[] st = MinimalPageOverview.requestStatus(r);
        top.addView(statusPill(st[0], statusFg(st[1]), statusBg(st[1]), false));
        card.addView(top);

        ScrollView sc = new ScrollView(host);
        sc.setVerticalScrollBarEnabled(false);
        LinearLayout body = column();
        body.setPadding(0, ui.dp(8), 0, 0);
        long ttft = (long) NativeData.dec(r, "ttft_ms");
        if (ttft <= 0) {
            ttft = (long) NativeData.dec(r, "ttft");
        }
        long ms = (long) NativeData.dec(r, "ms");
        detailRow(body, "时间", fullTime(NativeData.str(r, "t", "")));
        detailRow(body, "模型", NativeData.str(r, "served", NativeData.str(r, "model", "—")));
        detailRow(body, "Agent", NativeData.str(r, "agentName", NativeData.str(r, "agent", "—")));
        detailRow(body, "供应商", NativeData.str(r, "providerName", NativeData.str(r, "provider", "—")));
        String keyName = NativeData.str(r, "providerKeyName", "");
        if (!keyName.isEmpty()) {
            detailRow(body, "账号", keyName);
        }
        detailRow(body, "状态码", String.valueOf(NativeData.num(r, "status")));
        detailRow(body, "耗时", ms > 0 ? NativeData.ms(ms) : "—");
        detailRow(body, "首响", ttft > 0 ? NativeData.ms(ttft) : "—");
        int tries = NativeData.num(r, "tries");
        if (tries > 0) {
            detailRow(body, "尝试次数", String.valueOf(tries));
        }
        detailRow(body, "输入", NativeData.tokens(NativeData.lng(r, "in")));
        detailRow(body, "输出", NativeData.tokens(NativeData.lng(r, "out")));
        long cr = NativeData.lng(r, "cache_read");
        if (cr > 0) {
            detailRow(body, "缓存读取", NativeData.tokens(cr));
        }
        long cw = NativeData.lng(r, "cache_write");
        if (cw > 0) {
            detailRow(body, "缓存写入", NativeData.tokens(cw));
        }
        double hit = NativeData.cacheHit(r);
        if (cr > 0 || cw > 0) {
            detailRow(body, "缓存命中", NativeData.percent(hit));
        }
        double cost = NativeData.dec(r, "cost");
        if (cost > 0) {
            detailRow(body, "费用", NativeData.cost(cost));
        }
        String effort = NativeData.str(r, "effort", "");
        if (!effort.isEmpty()) {
            detailRow(body, "推理强度", effort);
        }
        String ep = NativeData.str(r, "ep", "");
        if (!ep.isEmpty()) {
            detailRow(body, "接口", ep);
        }
        String routeId = NativeData.str(r, "route_id", "");
        if (!routeId.isEmpty()) {
            detailRow(body, "路由 ID", routeId);
        }
        String err = NativeData.str(r, "err", "");
        if (!err.isEmpty()) {
            detailRow(body, "错误", err);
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

    /** 简单包一层 FrameLayout，避免额外 import。 */
    private static final class FrameLayoutWrap extends android.widget.FrameLayout {
        FrameLayoutWrap(android.content.Context c) {
            super(c);
        }
    }

    private void detailRow(LinearLayout parent, String k, String v) {
        LinearLayout r = row();
        r.setLayoutParams(matchWrap(9));
        r.setGravity(Gravity.TOP);
        TextView kt = text(k, 12.5f, cSub(), false);
        r.addView(kt, new LinearLayout.LayoutParams(ui.dp(74), ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView vt = text(v == null || v.isEmpty() ? "—" : v, 12.5f, cText(), false);
        vt.setLineSpacing(ui.dp(2), 1f);
        r.addView(vt, weight(1));
        parent.addView(r);
    }

    private static String fullTime(String iso) {
        long at = NativeData.parseTime(iso);
        if (at <= 0) {
            return "—";
        }
        try {
            return new SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()).format(new Date(at));
        } catch (Throwable t) {
            return NativeData.stamp(iso);
        }
    }
}
