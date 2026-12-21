package com.magpie.android;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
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
 * 极简模式 · 概览：今日请求大数字 + 小时趋势、成功率与首响、输出速度、网关信息、最近请求。
 */
final class MinimalPageOverview extends MinimalPage {

    private TextView gwKeyValue;
    private String gwSecret = "";
    private boolean gwLoaded;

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
        JSONObject usage = ur.ok() || ur.json() != null ? ur.json() : null;
        if (usage == null) {
            final String why = ur.why();
            host.post(() -> {
                failed(why);
                done();
            });
            return;
        }
        MagpieApi.Result rq = MagpieApi.requests(host, period, 3, MagpieApi.READ_MS);
        JSONArray rows = rq.ok() && rq.json() != null ? NativeData.arr(rq.json(), "rows") : new JSONArray();
        final JSONArray recent = rows;
        loadLanSecret();
        host.post(() -> {
            render(usage, recent);
            done();
        });
    }

    private void loadLanSecret() {
        LanInfo.lanSecretAsync(host, secret -> host.post(() -> {
            gwSecret = secret == null ? "" : secret;
            gwLoaded = true;
            if (gwKeyValue != null) {
                gwKeyValue.setText(keyDisplay());
            }
        }));
    }

    private String keyDisplay() {
        if (!gwLoaded) {
            return "读取中…";
        }
        if (gwSecret == null || gwSecret.isEmpty()) {
            return "magpie（本机默认）";
        }
        return gwSecret;
    }

    private String keyCopyValue() {
        if (!gwLoaded) {
            return null;
        }
        return gwSecret == null || gwSecret.isEmpty() ? "magpie" : gwSecret;
    }

    private void render(JSONObject u, JSONArray recent) {
        content.removeAllViews();
        gwKeyValue = null;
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

        // 今日 Token 用量（含缓存读取），放在大数字右侧
        long totalTokens = NativeData.lng(u, "input") + NativeData.lng(u, "output")
                + NativeData.lng(u, "cache_read") + NativeData.lng(u, "cache_write");
        View spacer = new View(host);
        bigRow.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        LinearLayout tokCol = column();
        tokCol.setGravity(Gravity.END);
        TextView tokLabel = text("今日 Token", 11.5f, cSub(), false);
        tokLabel.setGravity(Gravity.END);
        tokCol.addView(tokLabel);
        TextView tokVal = bigNum(NativeData.tokens(totalTokens), 27f, cText());
        LinearLayout.LayoutParams tvlp = wrap();
        tvlp.topMargin = ui.dp(2);
        tokVal.setGravity(Gravity.END);
        tokCol.addView(tokVal, tvlp);
        TextView tokNote = text("含缓存读取", 10.5f, cFaint(), false);
        tokNote.setGravity(Gravity.END);
        LinearLayout.LayoutParams tnlp = wrap();
        tnlp.topMargin = ui.dp(2);
        tokCol.addView(tokNote, tnlp);
        LinearLayout.LayoutParams tclp = wrap();
        tclp.leftMargin = ui.dp(10);
        tclp.bottomMargin = ui.dp(2);
        bigRow.addView(tokCol, tclp);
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
        double cacheHit = NativeData.cacheHit(u);
        LinearLayout m1 = card();
        m1.addView(text("缓存命中率", 12.5f, cSub(), false));
        TextView v1 = bigNum(NativeData.percent(cacheHit), 26f, cText());
        LinearLayout.LayoutParams v1lp = wrap();
        v1lp.topMargin = ui.dp(6);
        m1.addView(v1, v1lp);
        long saved = Math.round(cacheHit * calls / 100.0);
        m1.addView(text(calls > 0 ? "节省 " + NativeData.count(saved) + " 次请求" : "暂无请求",
                11.5f, cSub(), false));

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

        // 输出速度
        content.addView(speedCard(u));

        // 网关信息
        content.addView(gatewayCard());

        // 最近请求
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

    /** 输出速度卡：实际平均峰值 + 理论峰值（与完整模式同一套算法）。 */
    private View speedCard(JSONObject u) {
        long timed = NativeData.num(u, "timed");
        double ttftMs = NativeData.dec(u, "ttft_ms");
        long decodeMs = NativeData.lng(u, "decode_ms");
        long decodeOut = NativeData.lng(u, "decode_out");
        double actual = decodeMs > 0 && decodeOut > 0 ? decodeOut * 1000.0 / decodeMs : 0;
        double median = NativePageOverview.medianSpeed(u);

        LinearLayout card = cardMargin(12);
        card.addView(text("输出速度", 13.5f, cSub(), false));

        TextView big1 = bigNum(speedText(actual) + " token/秒", 32f, cText());
        LinearLayout.LayoutParams l1 = matchWrap(6);
        card.addView(big1, l1);
        card.addView(text("实际平均峰值", 11.5f, cFaint(), false), matchWrap(4));

        View d = divider();
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, ui.dp(0.7f)));
        dlp.topMargin = ui.dp(13);
        card.addView(d, dlp);

        TextView big2 = bigNum(speedText(median) + " token/秒", 22f, cText());
        card.addView(big2, matchWrap(12));
        card.addView(text("理论峰值", 11.5f, cFaint(), false), matchWrap(4));

        String note = timed > 0
                ? "首字平均 " + NativeData.ms(Math.round(ttftMs / timed)) + " · " + timed + " 次计时"
                : "没有首字计时数据";
        TextView noteTv = text(note, 11.5f, cSub(), false);
        card.addView(noteTv, matchWrap(12));
        return card;
    }

    private static String speedText(double v) {
        if (v <= 0) {
            return "—";
        }
        return v >= 100 ? String.valueOf(Math.round(v))
                : String.format(Locale.US, "%.0f", v);
    }

    /** 网关信息卡：地址与密钥整行展示，各自带复制按钮。 */
    private View gatewayCard() {
        String url = "http://" + Prefs.browserHost(host) + ":" + GatewayService.gatewayPort(host) + "/v1";
        LinearLayout card = cardMargin(12);
        card.addView(text("网关", 13.5f, cSub(), false));

        LinearLayout addrRow = gatewayRow("网关地址", url, false);
        addrRow.setLayoutParams(matchWrap(10));
        addrRow.setOnClickListener(v -> copyGatewayText("网关地址", url, false));
        card.addView(addrRow);

        View d = divider();
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, ui.dp(0.7f)));
        dlp.topMargin = ui.dp(12);
        dlp.bottomMargin = ui.dp(12);
        card.addView(d, dlp);

        TextView key = text(keyDisplay(), 13f, cText(), false);
        key.setTypeface(Typeface.MONOSPACE);
        key.setTextIsSelectable(true);
        gwKeyValue = key;
        LinearLayout keyRow = gatewayRow("密钥", key, true);
        keyRow.setOnClickListener(v -> copyKey());
        card.addView(keyRow);

        TextView note = text("本机调用 Authorization 可填任意值；其它设备用上方地址和密钥。",
                11.5f, cFaint(), false);
        note.setLineSpacing(ui.dp(2), 1f);
        card.addView(note, matchWrap(12));
        return card;
    }

    private LinearLayout gatewayRow(String label, String value, boolean monospace) {
        TextView tv = text(value, 13f, cText(), false);
        if (monospace) {
            tv.setTypeface(Typeface.MONOSPACE);
        }
        return gatewayRow(label, tv, true);
    }

    private LinearLayout gatewayRow(String label, TextView value, boolean copyable) {
        LinearLayout row = row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout col = column();
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        col.addView(text(label, 11.5f, cSub(), false));
        TextView val = value;
        val.setLayoutParams(matchWrap(4));
        col.addView(val);
        row.addView(col, clp);
        if (copyable) {
            TextView copy = text("复制", 12f, cAccent(), true);
            copy.setGravity(Gravity.CENTER);
            copy.setPadding(ui.dp(14), ui.dp(8), ui.dp(14), ui.dp(8));
            copy.setBackground(Minimal.pillStroke(ui, cAccentSoft(), cAccentSoft()));
            Motion.press(copy);
            LinearLayout.LayoutParams lp = wrap();
            lp.leftMargin = ui.dp(10);
            copy.setOnClickListener(v -> {
                if ("密钥".contentEquals(label)) {
                    copyKey();
                } else {
                    String url = "http://" + Prefs.browserHost(host) + ":" + GatewayService.gatewayPort(host) + "/v1";
                    copyGatewayText("网关地址", url, false);
                }
            });
            row.addView(copy, lp);
        }
        return row;
    }

    private void copyKey() {
        String key = keyCopyValue();
        if (key == null) {
            host.toastPublic("密钥还在读取，请稍候");
            return;
        }
        copyGatewayText("密钥", key, true);
    }

    private void copyGatewayText(String label, String value, boolean sensitive) {
        if (value == null || value.isEmpty()) {
            return;
        }
        if (sensitive) {
            Clip.sensitive(host, "Magpie", value);
        } else {
            try {
                ClipboardManager cm = (ClipboardManager) host.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("Magpie", value));
                }
            } catch (Throwable ignored) {
            }
        }
        host.toastPublic("已复制" + label);
    }

    private String todayLabel() {
        try {
            return new SimpleDateFormat("M 月 d 日 · EEEE", Locale.CHINA).format(new Date());
        } catch (Throwable t) {
            return "";
        }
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
