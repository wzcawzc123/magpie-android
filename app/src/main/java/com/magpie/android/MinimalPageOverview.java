package com.magpie.android;

import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 极简模式 · 概览：今日请求大数字 + 小时趋势、成功率与首响、额度留意、最近请求。
 */
final class MinimalPageOverview extends MinimalPage {

    private volatile int quotaGen;
    private LinearLayout quotaSlot;
    private volatile JSONObject lastUsage;

    MinimalPageOverview(NativeHome host) {
        super(host);
    }

    @Override
    String name() {
        return "概览";
    }

    @Override
    void load() {
        final String period = "today";
        MagpieApi.Result ur = MagpieApi.usage(host, period, MagpieApi.READ_MS);
        if (!ur.ok() && ur.json() == null) {
            final String why = ur.why();
            host.post(() -> {
                failed(why);
                done();
            });
            return;
        }
        JSONObject usage = ur.json();
        if (usage == null) {
            final String why = ur.why();
            host.post(() -> {
                failed(why);
                done();
            });
            return;
        }
        lastUsage = usage;
        MagpieApi.Result rq = MagpieApi.requests(host, period, 3, MagpieApi.READ_MS);
        JSONArray rows = rq.ok() && rq.json() != null ? NativeData.arr(rq.json(), "rows") : new JSONArray();
        final JSONArray recent = rows;
        JSONArray quotas = QuotaCache.snapshot();
        final JSONArray qSnapshot = quotas;

        host.post(() -> {
            render(usage, recent, qSnapshot);
            done();
        });
        fetchQuotasAsync();
    }

    private void fetchQuotasAsync() {
        final int gen = ++quotaGen;
        Thread t = new Thread(() -> {
            JSONArray merged = null;
            boolean reading = false;
            try {
                MagpieApi.Result r = MagpieApi.quotas(host);
                if (r.ok()) {
                    merged = QuotaCache.merge(r.array());
                    reading = r.reading;
                } else {
                    merged = QuotaCache.snapshot();
                }
            } catch (Throwable ignored) {
                merged = QuotaCache.snapshot();
            }
            final JSONArray q = merged;
            final boolean rd = reading;
            host.post(() -> {
                if (gen != quotaGen || !isAttached()) {
                    return;
                }
                if (quotaSlot != null && quotaSlot.getParent() != null) {
                    fillQuotaSlot(quotaSlot, q);
                }
                if (rd) {
                    recheckLater();
                }
            });
        }, "min-ov-quota");
        t.setDaemon(true);
        t.start();
    }

    private void render(JSONObject u, JSONArray recent, JSONArray quotas) {
        content.removeAllViews();
        long calls = NativeData.num(u, "calls");
        long errors = NativeData.num(u, "errors");
        long timed = NativeData.num(u, "timed");
        double ttftMs = NativeData.dec(u, "ttft_ms");

        // 页头
        View pill = statusPill(host.gatewayReady ? "已连接" : "启动中",
                host.gatewayReady ? cGreen() : cAmber(),
                host.gatewayReady ? cGreenSoft() : cAmberSoft(), true);
        content.addView(pageHeader("概览", todayLabel(), pill));

        // 今日请求
        LinearLayout hero = cardMargin(4);
        LinearLayout heroTop = row();
        heroTop.addView(text("今日请求", 13.5f, cSub(), false), weight(1));
        heroTop.addView(text("截至 " + new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date()),
                11.5f, cFaint(), false));
        hero.addView(heroTop);

        LinearLayout bigRow = row();
        bigRow.setGravity(Gravity.BOTTOM);
        bigRow.setLayoutParams(matchWrap(6));
        TextView big = bigNum(NativeData.count(calls), 46f, cText());
        bigRow.addView(big);
        TextView unit = text("次", 14f, cSub(), false);
        LinearLayout.LayoutParams ulp = wrap();
        ulp.leftMargin = ui.dp(8);
        ulp.bottomMargin = ui.dp(8);
        bigRow.addView(unit, ulp);
        hero.addView(bigRow);

        double success = calls > 0 ? (calls - errors) * 100.0 / calls : 100.0;
        String sub = "成功率 " + NativeData.percent(success)
                + (errors > 0 ? " · " + errors + " 次最终错误" : " · 无最终错误");
        TextView subTv = text(sub, 12f, errors > 0 ? cAmber() : cSub(), false);
        hero.addView(subTv);

        MinimalTrendChart chart = new MinimalTrendChart(host);
        JSONArray series = NativeData.arr(u, "series");
        int n = series.length();
        float[] vals = new float[n];
        String[] labels = new String[n];
        for (int i = 0; i < n; i++) {
            JSONObject s = NativeData.at(series, i);
            vals[i] = (float) NativeData.dec(s, "calls");
            labels[i] = NativeData.str(s, "label", "");
        }
        chart.style(cAccent(), cLine(), cFaint(), 60);
        chart.setData(vals, labels);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = ui.dp(10);
        hero.addView(chart, clp);
        content.addView(hero);

        // 成功率 / 首响
        LinearLayout metrics = row();
        metrics.setLayoutParams(matchWrap(12));
        LinearLayout m1 = card();
        m1.addView(text("请求成功率", 12.5f, cSub(), false));
        TextView v1 = bigNum(NativeData.percent(success), 26f, errors > 0 ? cAmber() : cText());
        LinearLayout.LayoutParams v1lp = wrap();
        v1lp.topMargin = ui.dp(6);
        m1.addView(v1, v1lp);
        m1.addView(text(errors > 0 ? errors + " 次最终错误" : "无最终错误", 11.5f, cSub(), false));

        LinearLayout m2 = card();
        m2.addView(text("首响均值", 12.5f, cSub(), false));
        long avgTtft = timed > 0 ? Math.round(ttftMs / timed) : 0;
        TextView v2 = bigNum(timed > 0 ? NativeData.ms(avgTtft) : "—", 26f, cText());
        LinearLayout.LayoutParams v2lp = wrap();
        v2lp.topMargin = ui.dp(6);
        m2.addView(v2, v2lp);
        m2.addView(text(timed > 0 ? timed + " 个计时样本" : "暂无计时样本", 11.5f, cSub(), false));

        LinearLayout.LayoutParams m1lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        m1lp.rightMargin = ui.dp(5);
        LinearLayout.LayoutParams m2lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        m2lp.leftMargin = ui.dp(5);
        metrics.addView(m1, m1lp);
        metrics.addView(m2, m2lp);
        content.addView(metrics);

        // 需要留意
        LinearLayout warnHead = sectionHead("需要留意", "额度");
        warnHead.setLayoutParams(matchWrap(20));
        content.addView(warnHead);
        quotaSlot = column();
        quotaSlot.setBackground(Minimal.cardBg(ui));
        quotaSlot.setClipToOutline(true);
        quotaSlot.setOutlineProvider(android.view.ViewOutlineProvider.BACKGROUND);
        LinearLayout.LayoutParams qlp = matchWrap(8);
        content.addView(quotaSlot, qlp);
        fillQuotaSlot(quotaSlot, quotas);

        // 当前活动（最近请求）
        LinearLayout actHead = sectionHead("最近请求", "今日");
        actHead.setLayoutParams(matchWrap(20));
        content.addView(actHead);
        LinearLayout actCard = column();
        actCard.setBackground(Minimal.cardBg(ui));
        actCard.setClipToOutline(true);
        actCard.setOutlineProvider(android.view.ViewOutlineProvider.BACKGROUND);
        LinearLayout.LayoutParams alp = matchWrap(8);
        content.addView(actCard, alp);
        if (recent.length() == 0) {
            TextView empty = text("今天还没有请求。", 12.5f, cSub(), false);
            empty.setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(16));
            actCard.addView(empty);
        } else {
            int shown = Math.min(2, recent.length());
            for (int i = 0; i < shown; i++) {
                JSONObject r = NativeData.at(recent, i);
                if (r == null) {
                    continue;
                }
                if (i > 0) {
                    View d = divider();
                    LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, ui.dp(0.7f)));
                    dlp.leftMargin = ui.dp(16);
                    dlp.rightMargin = ui.dp(16);
                    actCard.addView(d, dlp);
                }
                actCard.addView(recentRow(r));
            }
        }

        TextView foot = text("成功含改道后成功；改道与最终错误分开计数。",
                11.5f, cFaint(), false);
        foot.setLayoutParams(matchWrap(16));
        foot.setPadding(ui.dp(4), 0, ui.dp(4), 0);
        content.addView(foot);
    }

    private String todayLabel() {
        try {
            return new SimpleDateFormat("M 月 d 日 · EEEE", Locale.CHINA).format(new Date());
        } catch (Throwable t) {
            return "";
        }
    }

    private void fillQuotaSlot(LinearLayout slot, JSONArray quotas) {
        if (slot == null) {
            return;
        }
        slot.removeAllViews();
        if (quotas == null || quotas.length() == 0) {
            TextView t = text("正在读取额度…", 12.5f, cSub(), false);
            t.setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(16));
            slot.addView(t);
            return;
        }
        int shown = 0;
        boolean first = true;
        for (int i = 0; i < quotas.length() && shown < 2; i++) {
            JSONObject q = NativeData.at(quotas, i);
            if (q == null) {
                continue;
            }
            JSONObject w = MinimalQuota.mainWindow(q);
            double pct = MinimalQuota.usedPct(w);
            if (pct < 75) {
                continue;
            }
            if (!first) {
                View d = divider();
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, ui.dp(0.7f)));
                dlp.leftMargin = ui.dp(16);
                dlp.rightMargin = ui.dp(16);
                slot.addView(d, dlp);
            }
            first = false;
            shown++;
            slot.addView(quotaWarnRow(q, w, pct));
        }
        if (shown == 0) {
            LinearLayout okRow = row();
            okRow.setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14));
            okRow.addView(dot(cGreen(), 7));
            TextView t = text("额度正常，暂无需留意的账号", 12.5f, cSub(), false);
            LinearLayout.LayoutParams tlp = wrap();
            tlp.leftMargin = ui.dp(10);
            okRow.addView(t, tlp);
            slot.addView(okRow);
        }
    }

    private View quotaWarnRow(JSONObject q, JSONObject w, double pct) {
        LinearLayout r = row();
        r.setPadding(ui.dp(16), ui.dp(12), ui.dp(14), ui.dp(12));
        LinearLayout iconBox = new LinearLayout(host);
        iconBox.setGravity(Gravity.CENTER);
        iconBox.setBackground(Minimal.round(ui, cAccentSoft(), 12f));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(ui.dp(36), ui.dp(36));
        android.widget.ImageView ic = new android.widget.ImageView(host);
        ic.setImageResource(R.drawable.ic_gauge);
        ic.setColorFilter(cAccent());
        iconBox.addView(ic, new LinearLayout.LayoutParams(ui.dp(18), ui.dp(18)));
        r.addView(iconBox, ilp);

        LinearLayout col = column();
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        clp.leftMargin = ui.dp(12);
        String label = MinimalQuota.accountLabel(q);
        col.addView(text(label, 13.5f, cText(), true));
        String name = MinimalQuota.windowTitle(w);
        String s = "已用 " + String.format(Locale.US, "%.1f%%", pct)
                + (name.isEmpty() ? "" : " · " + name);
        TextView st = text(s, 11.5f, pct >= 90 ? cRed() : cAmber(), false);
        LinearLayout.LayoutParams stlp = wrap();
        stlp.topMargin = ui.dp(3);
        col.addView(st, stlp);
        r.addView(col, clp);
        TextView arrow = text("›", 18f, cFaint(), false);
        r.addView(arrow);
        r.setOnClickListener(v -> MinimalQuota.showDetail(host, ui, q));
        return r;
    }

    private View recentRow(JSONObject r) {
        LinearLayout row = row();
        row.setPadding(ui.dp(16), ui.dp(13), ui.dp(16), ui.dp(13));
        LinearLayout iconBox = new LinearLayout(host);
        iconBox.setGravity(Gravity.CENTER);
        iconBox.setBackground(Minimal.round(ui, cAccentSoft(), 12f));
        android.widget.ImageView ic = new android.widget.ImageView(host);
        ic.setImageResource(R.drawable.ic_terminal);
        ic.setColorFilter(cAccent());
        iconBox.addView(ic, new LinearLayout.LayoutParams(ui.dp(18), ui.dp(18)));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(ui.dp(36), ui.dp(36));
        row.addView(iconBox, ilp);

        LinearLayout col = column();
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        clp.leftMargin = ui.dp(12);
        String model = NativeData.str(r, "model", "");
        if (model.isEmpty()) {
            model = NativeData.str(r, "served", NativeData.str(r, "ep", "请求"));
        }
        TextView name = text(model, 13.5f, cText(), true);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        col.addView(name);
        String agent = NativeData.str(r, "agentName", NativeData.str(r, "agent", ""));
        String provider = NativeData.str(r, "providerName", NativeData.str(r, "provider", ""));
        String sub = join(" · ", agent, provider);
        TextView st = text(sub, 11.5f, cSub(), false);
        st.setSingleLine(true);
        st.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams stlp = wrap();
        stlp.topMargin = ui.dp(3);
        col.addView(st, stlp);
        row.addView(col, clp);

        // 状态胶囊
        String[] stt = requestStatus(r);
        TextView pill = statusPill(stt[0], statusFg(stt[1]), statusBg(stt[1]), false);
        row.addView(pill);
        return row;
    }

    static String[] requestStatus(JSONObject r) {
        if (r == null) {
            return new String[]{"未知", "gray"};
        }
        int status = NativeData.num(r, "status");
        boolean canceled = NativeData.flag(r, "canceled") || status == 499;
        String err = NativeData.str(r, "err", "");
        if (canceled) {
            return new String[]{"已取消", "gray"};
        }
        if (status >= 400 || !err.isEmpty()) {
            return new String[]{"失败", "red"};
        }
        if (status == 0) {
            return new String[]{"处理中", "accent"};
        }
        return new String[]{"成功", "green"};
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

    static String join(String sep, String a, String b) {
        if (a == null) a = "";
        if (b == null) b = "";
        if (a.isEmpty()) return b;
        if (b.isEmpty()) return a;
        return a + sep + b;
    }
}
