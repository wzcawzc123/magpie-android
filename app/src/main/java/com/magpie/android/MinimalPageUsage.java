package com.magpie.android;

import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 极简模式 · 用量：今日/近 7 天、累计 Token 堆叠条、按模型分布、账号额度。
 */
final class MinimalPageUsage extends MinimalPage {

    private String period = "today";
    private volatile int quotaGen;
    private LinearLayout quotaSlot;
    private volatile JSONArray cachedQuotas;

    MinimalPageUsage(NativeHome host) {
        super(host);
    }

    @Override
    String name() {
        return "用量";
    }

    @Override
    void savePageState(android.os.Bundle out) {
        out.putString("period", period);
    }

    @Override
    void restorePageState(android.os.Bundle in) {
        String p = in.getString("period");
        if ("today".equals(p) || "7d".equals(p)) {
            period = p;
        }
    }

    @Override
    void load() {
        final String p = period;
        MagpieApi.Result r = MagpieApi.usage(host, p, MagpieApi.READ_MS);
        JSONObject usage = r.ok() ? r.json() : null;
        if (usage == null) {
            final String why = r.why();
            host.post(() -> {
                failed(why);
                done();
            });
            return;
        }
        JSONArray q = cachedQuotas != null ? cachedQuotas : QuotaCache.snapshot();
        final JSONArray quotas = q;
        host.post(() -> {
            render(usage, quotas);
            done();
        });
        fetchQuotasAsync();
    }

    private void fetchQuotasAsync() {
        final int gen = ++quotaGen;
        Thread t = new Thread(() -> {
            JSONArray merged;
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
            cachedQuotas = q;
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
        }, "min-usage-quota");
        t.setDaemon(true);
        t.start();
    }

    private void render(JSONObject u, JSONArray quotas) {
        content.removeAllViews();
        content.addView(pageHeader("用量", "Token、缓存与账号额度", null));
        content.addView(periodBar());

        long in = NativeData.lng(u, "input");
        long out = NativeData.lng(u, "output");
        long cacheRead = NativeData.lng(u, "cache_read");
        long cacheWrite = NativeData.lng(u, "cache_write");
        long total = in + out + cacheRead + cacheWrite;
        double hit = NativeData.cacheHit(u);

        // 总览卡
        LinearLayout main = cardMargin(12);
        LinearLayout top = row();
        top.addView(text("累计 Token", 12.5f, cSub(), false), weight(1));
        top.addView(text("含缓存读取", 11.5f, cFaint(), false));
        main.addView(top);

        LinearLayout bigRow = row();
        bigRow.setGravity(Gravity.BOTTOM);
        bigRow.setLayoutParams(matchWrap(4));
        bigRow.addView(bigNum(NativeData.tokens(total), 42f, cText()));
        TextView unit = text("token", 13f, cSub(), false);
        LinearLayout.LayoutParams ulp = wrap();
        ulp.leftMargin = ui.dp(8);
        ulp.bottomMargin = ui.dp(7);
        bigRow.addView(unit, ulp);
        main.addView(bigRow);

        main.addView(stackedBar(cacheRead, in, out, cacheWrite, total), matchWrap(12));

        LinearLayout legend = row();
        legend.setLayoutParams(matchWrap(10));
        addLegend(legend, "缓存", cAccent());
        addLegend(legend, "未缓存", Minimal.accentAlt(host));
        addLegend(legend, "输出", cAccentSoft());
        addLegend(legend, "写入", cTrack());
        main.addView(legend);

        LinearLayout hitRow = row();
        hitRow.setLayoutParams(matchWrap(12));
        hitRow.addView(text("缓存命中率 " + NativeData.percent(hit), 12.5f, cSub(), false), weight(1));
        hitRow.addView(text("today".equals(period) ? "今日" : "近 7 天", 11.5f, cFaint(), false));
        main.addView(hitRow);
        content.addView(main);

        // 按模型分布
        LinearLayout modelsHead = sectionHead("按模型分布", "Token");
        modelsHead.setLayoutParams(matchWrap(20));
        content.addView(modelsHead);
        content.addView(modelsBlock(u, total));

        // 账号额度
        LinearLayout qHead = sectionHead("账号额度", "只读");
        qHead.setLayoutParams(matchWrap(20));
        content.addView(qHead);
        quotaSlot = column();
        quotaSlot.setBackground(Minimal.cardBg(ui));
        quotaSlot.setClipToOutline(true);
        quotaSlot.setOutlineProvider(android.view.ViewOutlineProvider.BACKGROUND);
        content.addView(quotaSlot, matchWrap(8));
        fillQuotaSlot(quotaSlot, quotas);
    }

    private View periodBar() {
        LinearLayout track = new LinearLayout(host);
        track.setOrientation(LinearLayout.HORIZONTAL);
        track.setBackground(Minimal.pill(ui, cTrack()));
        track.setPadding(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(4));
        String[] names = {"今日", "近 7 天"};
        String[] values = {"today", "7d"};
        for (int i = 0; i < names.length; i++) {
            final String value = values[i];
            boolean on = value.equals(period);
            TextView tv = text(names[i], 13f, on ? cAccent() : cSub(), on);
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(0, ui.dp(9), 0, ui.dp(9));
            tv.setBackground(on
                    ? ui.roundStroke(Minimal.card(host), 999f, Minimal.cardStroke(host), 1f)
                    : null);
            tv.setOnClickListener(v -> {
                if (value.equals(period)) {
                    return;
                }
                period = value;
                refresh(true);
            });
            track.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        return track;
    }

    private View stackedBar(long cacheRead, long input, long output, long cacheWrite, long total) {
        LinearLayout bar = new LinearLayout(host);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackground(Minimal.pill(ui, cTrack()));
        bar.setClipToOutline(true);
        int h = ui.dp(9);
        if (total <= 0) {
            bar.addView(new View(host), new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, h));
            return bar;
        }
        long[] parts = {cacheRead, input, output, cacheWrite};
        int[] colors = {cAccent(), Minimal.accentAlt(host), cAccentSoft(), cTrack()};
        for (int i = 0; i < parts.length; i++) {
            if (parts[i] <= 0) {
                continue;
            }
            View seg = new View(host);
            seg.setBackgroundColor(colors[i]);
            bar.addView(seg, new LinearLayout.LayoutParams(0, h, parts[i]));
        }
        return bar;
    }

    private void addLegend(LinearLayout row, String label, int color) {
        LinearLayout item = row();
        LinearLayout.LayoutParams lp = wrap();
        lp.rightMargin = ui.dp(12);
        item.setLayoutParams(lp);
        item.addView(dot(color, 7));
        TextView t = text(label, 11.5f, cSub(), false);
        LinearLayout.LayoutParams tlp = wrap();
        tlp.leftMargin = ui.dp(5);
        item.addView(t, tlp);
        row.addView(item);
    }

    private View modelsBlock(JSONObject u, long total) {
        LinearLayout box = column();
        JSONArray models = NativeData.arr(u, "models");
        if (models.length() == 0) {
            TextView t = text("这个周期没有模型调用。", 12.5f, cSub(), false);
            t.setPadding(ui.dp(4), ui.dp(6), ui.dp(4), ui.dp(6));
            box.addView(t);
            return box;
        }
        Map<String, Long> agg = new LinkedHashMap<>();
        for (int i = 0; i < models.length(); i++) {
            JSONObject m = NativeData.at(models, i);
            if (m == null) {
                continue;
            }
            String name = NativeData.str(m, "model", "");
            if (name.isEmpty()) {
                name = NativeData.str(m, "id", "?");
            }
            long tok = NativeData.lng(m, "input") + NativeData.lng(m, "output")
                    + NativeData.lng(m, "cache_read") + NativeData.lng(m, "cache_write");
            agg.put(name, (agg.containsKey(name) ? agg.get(name) : 0L) + tok);
        }
        List<Map.Entry<String, Long>> list = new ArrayList<>(agg.entrySet());
        Collections.sort(list, (a, b) -> Long.compare(b.getValue(), a.getValue()));
        long max = 1;
        for (Map.Entry<String, Long> e : list) {
            max = Math.max(max, e.getValue());
        }
        long sum = 0;
        for (Map.Entry<String, Long> e : list) {
            sum += e.getValue();
        }
        if (sum <= 0) {
            sum = Math.max(1, total);
        }
        int shown = Math.min(5, list.size());
        for (int i = 0; i < shown; i++) {
            Map.Entry<String, Long> e = list.get(i);
            long tok = e.getValue();
            double pct = sum > 0 ? tok * 100.0 / sum : 0;
            LinearLayout line = row();
            line.setLayoutParams(matchWrap(i == 0 ? 6 : 12));
            TextView name = text(e.getKey(), 13.5f, cText(), true);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            line.addView(name, weight(1));
            TextView val = text(NativeData.tokens(tok) + "  "
                    + String.format(Locale.US, "%.1f%%", pct), 12f, cSub(), false);
            line.addView(val);
            box.addView(line);
            View track = bar((float) (tok / (double) max), cAccent(), cTrack());
            box.addView(track, matchWrap(6));
        }
        if (list.size() > shown) {
            long other = 0;
            for (int i = shown; i < list.size(); i++) {
                other += list.get(i).getValue();
            }
            LinearLayout line = row();
            line.setLayoutParams(matchWrap(12));
            line.addView(text("其他 " + (list.size() - shown) + " 个模型", 13f, cSub(), true), weight(1));
            line.addView(text(NativeData.tokens(other) + "  "
                    + String.format(Locale.US, "%.1f%%", other * 100.0 / sum), 12f, cSub(), false));
            box.addView(line);
            box.addView(bar((float) (other / (double) max), cAccent(), cTrack()), matchWrap(6));
        }
        return box;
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
        int maxShow = 12;
        int shown = 0;
        for (int i = 0; i < quotas.length() && shown < maxShow; i++) {
            JSONObject q = NativeData.at(quotas, i);
            if (q == null) {
                continue;
            }
            if (shown > 0) {
                View d = divider();
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, ui.dp(0.7f)));
                dlp.leftMargin = ui.dp(16);
                dlp.rightMargin = ui.dp(16);
                slot.addView(d, dlp);
            }
            slot.addView(quotaRow(q));
            shown++;
        }
        if (quotas.length() > shown) {
            TextView more = text("还有 " + (quotas.length() - shown) + " 个账号，去完整模式或控制后台查看",
                    11.5f, cFaint(), false);
            more.setPadding(ui.dp(16), ui.dp(10), ui.dp(16), ui.dp(14));
            slot.addView(more);
        }
    }

    private View quotaRow(JSONObject q) {
        LinearLayout box = column();
        box.setPadding(ui.dp(16), ui.dp(13), ui.dp(16), ui.dp(13));
        box.setOnClickListener(v -> MinimalQuota.showDetail(host, ui, q));

        JSONObject w = MinimalQuota.mainWindow(q);
        double pct = MinimalQuota.usedPct(w);
        String label = MinimalQuota.accountLabel(q);
        String provider = MinimalQuota.providerLabel(q);

        LinearLayout line = row();
        TextView name = text(label, 13.5f, cText(), true);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        line.addView(name, weight(1));
        if (pct < 0) {
            line.addView(text("未知", 11.5f, cFaint(), false));
        } else if (pct >= 90) {
            line.addView(statusPill("额度紧张", cRed(), cRedSoft(), false));
        } else if (pct >= 75) {
            line.addView(statusPill("额度偏低", cAmber(), cAmberSoft(), false));
        }
        box.addView(line);

        String sub;
        if (pct < 0) {
            sub = "供应商未提供额度";
        } else {
            sub = "已用 " + String.format(Locale.US, "%.1f%%", pct);
            String reset = MinimalQuota.resetLabel(w);
            if (!reset.isEmpty()) {
                sub += " · " + reset;
            }
            String win = MinimalQuota.windowTitle(w);
            if (!win.isEmpty()) {
                sub += " · " + win;
            }
            if (!provider.isEmpty()) {
                sub = provider + " · " + sub;
            }
        }
        TextView s = text(sub, 11.5f, pct >= 90 ? cRed() : cSub(), false);
        LinearLayout.LayoutParams slp = wrap();
        slp.topMargin = ui.dp(4);
        box.addView(s, slp);

        if (pct >= 0) {
            int color = pct >= 90 ? cRed() : pct >= 75 ? cAmber() : cAccent();
            View track = bar((float) (pct / 100.0), color, cTrack());
            box.addView(track, matchWrap(9));
        }
        return box;
    }
}
