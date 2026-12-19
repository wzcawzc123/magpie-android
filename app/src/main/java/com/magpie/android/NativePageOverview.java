package com.magpie.android;

import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 概览：今天用了多少、还剩多少、网关怎么样。
 *
 * <p>三块内容，从上到下：
 * <ol>
 *   <li>今日数字：token / 请求 / 费用 / 缓存命中 —— 一张卡四列</li>
 *   <li>近 24 小时趋势：迷你柱状图</li>
 *   <li>额度卡横滑：每个账号还剩多少、什么时候重置</li>
 *   <li>网关状态：地址、端口、局域网</li>
 * </ol>
 *
 * <p>数据来源都在 magpie 的 /api/usage 与 /api/usage/quotas。
 */
final class NativePageOverview extends NativePage {

    /** 额度要问供应商，很贵：同一份结果 20 分钟内不重复拉。 */
    private static final long QUOTA_TTL = 20 * 60 * 1000L;

    /**
     * 还在读的时候重提不受 TTL 管。
     *
     * <p>原来的 bug：recheckLater 排了刷新，但刷新一看「两分钟内刚拉过」就
     * 直接拿缓存返回，于是 magpie 还在陆续回来的那几家永远没机会被装上来 ——
     * 页面上就永远只有第一批卡。
     */
    private volatile boolean quotaPending;

    /** 当前选的周期：今天 / 24 小时 / 7 天 / 30 天 / 全部。 */
    @Override
    void savePageState(android.os.Bundle out) {
        out.putString("period", period);
        out.putString("pfilter", providerFilter);
        out.putString("mfilter", modelFilter);
    }

    @Override
    void restorePageState(android.os.Bundle in) {
        String v = in.getString("period");
        if (v != null && !v.isEmpty()) {
            period = v;
        }
        String pf = in.getString("pfilter");
        if (pf != null) {
            providerFilter = pf;
        }
        String mf = in.getString("mfilter");
        if (mf != null) {
            modelFilter = mf;
        }
    }

    private String period = "today";
    /** 趋势明细 series（与 usage 一起预加载，供按住 tooltip 使用）。 */
    private org.json.JSONArray trendSeries;
    /** 供应商 / 模型筛选（空串=全部）。 */
    private String providerFilter = "";
    private String modelFilter = "";
    /** 网络最新数据是否已到（防止缓存渲染晚到、倒序覆盖最新）。 */
    private volatile boolean netArrived = false;
    private final java.util.List<String> providerOptions = new java.util.ArrayList<>();
    private final java.util.List<String> modelOptions = new java.util.ArrayList<>();

    private JSONArray cachedQuotas;
    /** 记下这份缓存对应的 QuotaCache 版本，变了就作废。 */
    private int cachedQuotaVersion = -1;
    private String cachedQuotaWhy;
    private long quotaAt;

    NativePageOverview(NativeHome host) {
        super(host);
    }

    @Override
    String name() {
        return "概览";
    }

    @Override
    void load() {
        // 用量是本地日志算的，很快就回来；额度要问供应商，可能十几秒。
        // 所以分两步画：先把数字摆上去，额度那块慢慢补，别让整页空着等。
        final String p = period;
        netArrived = false;
        final String cacheKey = "ov:" + p + ":" + providerFilter + ":" + modelFilter;

        // 1) 先读本地缓存，立刻画出上次的数（不白屏）
        JSONObject cachedU = null;
        try {
            String c = UsageCache.get(host, cacheKey);
            if (c != null) {
                cachedU = new JSONObject(c);
            }
        } catch (Exception ignored) {
        }
        final boolean hasCache = cachedU != null;
        // 只在首次进入(页面还没内容)才先渲缓存；页面已有内容时【不】renderCached（避免二次 removeAllViews 重建），
        // 有内容时的轻提示由 NativePage.refresh() 顶部的 headerSpinner 负责。
        if (hasCache && !painted && !netArrived) {
            final JSONObject cu = cachedU;
            final java.util.List<String> cpv = new java.util.ArrayList<>();
            final java.util.List<String> cmv = new java.util.ArrayList<>();
            UsageFilterView.collectCandidates(cu, cpv, cmv);
            host.post(() -> renderCached(cu, cpv, cmv));
        }

        // 2) 再从 magpie 拉最新：/api/usage 与 /api/usage/requests?limit=1 相互独立，并行发（load() 在 host.bg 后台线程里，join 不卡主线程）
        final int tmo = hasCache ? 9000 : MagpieApi.READ_MS;
        final MagpieApi.Result[] baseBox = new MagpieApi.Result[1];
        final org.json.JSONArray[] seriesBox = new org.json.JSONArray[1];
        Thread t1 = new Thread(() -> baseBox[0] = MagpieApi.usage(host, p, tmo), "ov-usage");
        Thread t2 = new Thread(() -> {
            try {
                MagpieApi.Result rq = MagpieApi.requests(host, p, 1);
                if (rq.ok() && rq.json() != null) {
                    seriesBox[0] = NativeData.arr(rq.json(), "series");
                }
            } catch (Throwable ignored) {
            }
        }, "ov-series");
        t1.start();
        t2.start();
        try {
            t1.join();
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
        try {
            t2.join();
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
        MagpieApi.Result base = baseBox[0];
        if (base == null || !base.ok()) {
            String why = base.why();
            host.post(() -> {
                if (hasCache) {
                    clearCacheHint();
                    host.toastPublic("更新超时/失败，显示缓存");
                } else {
                    failed(why);
                }
                done();
            });
            return;
        }
        JSONObject baseJson = base.json();
        final java.util.List<String> pv = new java.util.ArrayList<>();
        final java.util.List<String> mv = new java.util.ArrayList<>();
        UsageFilterView.collectCandidates(baseJson, pv, mv);
        boolean filtered = (providerFilter != null && !providerFilter.isEmpty())
                || (modelFilter != null && !modelFilter.isEmpty());
        final JSONObject u;
        if (filtered) {
            MagpieApi.Result f = MagpieApi.usageFiltered(host, p, providerFilter, modelFilter,
                    hasCache ? 9000 : MagpieApi.READ_MS);
            if (!f.ok()) {
                String why = f.why();
                host.post(() -> {
                    if (hasCache) {
                        clearCacheHint();
                        host.toastPublic("更新超时/失败，显示缓存");
                    } else {
                        failed(why);
                    }
                    done();
                });
                return;
            }
            u = UsageFilterView.adaptFiltered(f.json());
        } else {
            u = baseJson;
        }
        try {
            UsageCache.put(host, cacheKey, u.toString());
        } catch (Exception ignored) {
        }
        // 趋势桶明细（按模型拆分）已在上面的 t2 里与 usage 并行拉取。
        //
        // 但它是「全量」的：/api/usage/requests 没带 provider/model 过滤。
        // 一旦用户选了供应商/模型筛选，图上画的是筛选后的数，明细却还是全局的 ——
        // 长按浮窗会把别人家的模型和 token 报出来。这种时候宁可不显示明细，
        // 也不能给错数。
        trendSeries = filtered ? null : seriesBox[0];
        boolean fresh = !quotaPending && cachedQuotas != null
                && cachedQuotaVersion == QuotaCache.version()
                && System.currentTimeMillis() - quotaAt < QUOTA_TTL;
        JSONArray shown = fresh ? cachedQuotas : QuotaCache.snapshot();
        String shownWhy = fresh ? cachedQuotaWhy : null;

        netArrived = true;
        host.post(() -> rebuildKeepingScroll(() -> {
            providerOptions.clear();
            providerOptions.addAll(pv);
            modelOptions.clear();
            modelOptions.addAll(mv);
            content.removeAllViews();
            content.addView(UsageFilterView.periodBar(host, ui, period, v -> onPeriodPicked(v)));
            content.addView(UsageFilterView.dropdownRow(host, ui,
                    "全部供应商", providerFilter, providerOptions,
                    v -> {
                        providerFilter = v;
                        refresh(true);
                    },
                    "全部模型", modelFilter, modelOptions,
                    v -> {
                        modelFilter = v;
                        refresh(true);
                    }));
            content.addView(heroCard(u));
            content.addView(trendCard(u));
            if (shown != null && shown.length() > 0) {
                content.addView(quotaSection(shown));
            } else {
                content.addView(quotaLoading(fresh));
            }
            content.addView(gatewayCard());
            // 首次装配时卡片依次淡入上移（Motion 内部按 tag 只跑一次，
            // 40 秒那轮 refresh 不会重放）
            Motion.staggerIn(content);
        }));

        if (fresh) {
            host.post(this::done);
            return;
        }

        MagpieApi.Result quotas = MagpieApi.quotas(host);
        JSONArray q = quotas.ok() ? QuotaCache.merge(quotas.array()) : QuotaCache.snapshot();
        String why = quotas.ok() ? null : quotas.why();
        boolean reading = quotas.ok() && quotas.reading;
        quotaPending = reading;
        if (quotas.ok()) {
            cachedQuotas = QuotaCache.snapshot();
            cachedQuotaVersion = QuotaCache.version();
            cachedQuotaWhy = null;
        } else {
            cachedQuotaWhy = why;
        }
        quotaAt = System.currentTimeMillis();

        host.post(() -> {
            // 只换掉额度那一块，上面的数字不动，滚动位置也不会跳
            View old = quotaBlock;
            int index = old == null ? -1 : content.indexOfChild(old);
            View now = q != null && q.length() > 0 ? quotaSection(q) : quotaEmpty(why);
            if (index >= 0) {
                content.removeViewAt(index);
                content.addView(now, index);
            } else {
                content.addView(now);
            }
            quotaBlock = now;
            done();
            // 卡还在读：过一会儿自己再问一次，别让用户手动刷
            if (reading) {
                recheckLater();
            } else {
                rechecksDone();
            }
        });
    }

    /** 额度那一块当前挂着的视图，用来原地替换。 */
    private View quotaBlock;

    /** 概览页顶部的「实时输出」卡：长轮询 trace，只在页面挂前台时跑。 */
    private LiveOutput liveOut;

    private View quotaLoading(boolean stale) {
        LinearLayout card = ui.cardWithMargin();
        card.addView(Pastel.sectionHeader(host, ui, R.drawable.ic_circle_user_round,
                "账号额度", Pastel.LAVENDER, null));
        TextView t = ui.text(stale ? "正在重新读取额度…"
                        : "正在向各家供应商要额度，通常十几秒 —— 上面这些数字已经出来了，先看它们。",
                Ui.SP_BODY, M3.ON_SURFACE_VARIANT, false);
        t.setLayoutParams(ui.matchWrap(8));
        t.setLineSpacing(ui.dp(2), 1f);
        card.addView(t);
        quotaBlock = card;
        return card;
    }

    // ------------------------------------------------------------------
    // 时间范围
    // ------------------------------------------------------------------

    /** 所有周期选项：值 → 显示名。跟网页那个下拉一致。 */
    /** 缓存优先：先用上次的 usage 立刻画（额度区先 loading），等后台最新覆盖。 */
    private void renderCached(JSONObject u, java.util.List<String> pv, java.util.List<String> mv) {
        if (netArrived) {
            return;
        }
        rebuildKeepingScroll(() -> {
        providerOptions.clear();
        providerOptions.addAll(pv);
        modelOptions.clear();
        modelOptions.addAll(mv);
        content.removeAllViews();
        cacheHint = ui.text("缓存 · 更新中…", Ui.SP_TINY, M3.ON_SURFACE_VARIANT, false);
        cacheHint.setPadding(ui.dp(20), ui.dp(4), ui.dp(20), 0);
        content.addView(cacheHint);
        content.addView(UsageFilterView.periodBar(host, ui, period, v -> onPeriodPicked(v)));
        content.addView(UsageFilterView.dropdownRow(host, ui,
                "全部供应商", providerFilter, providerOptions,
                v -> {
                    providerFilter = v;
                    refresh(true);
                },
                "全部模型", modelFilter, modelOptions,
                v -> {
                    modelFilter = v;
                    refresh(true);
                }));
        content.addView(heroCard(u));
        content.addView(trendCard(u));
        content.addView(quotaLoading(false));
        content.addView(gatewayCard());
            });
    }

    /** 周期胶囊点了之后：换周期并重取（筛选保留）。 */
    private void onPeriodPicked(String v) {
        if (v == null || v.equals(period)) {
            return;
        }
        period = v;
        refresh(true);
    }

    private static final String[][] PERIODS = {
            {"today", "今天"},
            {"last:24h0m0s", "24 小时"},
            {"7d", "7 天"},
            {"30d", "30 天"},
            {"all", "全部"},
    };

    /** 每个周期一个固定色相，选中时用它上色（和底部栏、菜单卡片同一套语汇）。 */
    private static final int[] PERIOD_HUES = {
            Pastel.SKY, Pastel.TEAL, Pastel.MINT, Pastel.SAND, Pastel.VIOLET,
    };

    private int periodHue(String value) {
        for (int i = 0; i < PERIODS.length; i++) {
            if (PERIODS[i][0].equals(value)) {
                return PERIOD_HUES[i];
            }
        }
        return Pastel.TEAL;
    }

    /**
     * 时间范围横条：一排胶囊，选中的那颗带底色。
     *
     * <p>网页是下拉菜单，手机上横排点一下就换更快，也少一次弹窗。
     */
    private View periodBar() {
        // 设计稿：下划线选中态（青色文字 + 短横线），等宽均分，无胶囊背景
        if (ui.design) {
            LinearLayout row = ui.row();
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.setMargins(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(2));
            row.setLayoutParams(rlp);
            for (String[] opt : PERIODS) {
                final String value = opt[0];
                boolean on = value.equals(period);
                int hue = periodHue(value);
                TextView t = on
                        ? ui.textColor(opt[1], Ui.SP_BODY_LG, Pastel.fg(host, hue), on)
                        : ui.text(opt[1], Ui.SP_BODY_LG, M3.ON_SURFACE_VARIANT, on);
                t.setGravity(Gravity.CENTER);
                t.setPadding(0, ui.dp(8), 0, ui.dp(8));
                // 选中时文字下画一条同色相细短下划线（2dp 高）
                t.setBackground(on ? underline(Pastel.fg(host, hue), ui.dp(16), ui.dp(2))
                        : null);
                t.setOnClickListener(v -> {
                    if (!value.equals(period)) {
                        period = value;
                        refresh(true);
                    }
                });
                row.addView(t, ui.weight(1));
            }
            return row;
        }

        LinearLayout row = ui.row();
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.setMargins(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(2));
        row.setLayoutParams(rlp);

        for (String[] opt : PERIODS) {
            final String value = opt[0];
            boolean on = value.equals(period);
            int hue = periodHue(value);
            TextView t = on
                    ? ui.textColor(opt[1], Ui.SP_BODY, Pastel.fg(host, hue), on)
                    : ui.text(opt[1], Ui.SP_BODY, M3.ON_SURFACE_VARIANT, on);
            t.setGravity(android.view.Gravity.CENTER);
            t.setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8));
            t.setBackground(on ? ui.round(Pastel.fill(host, hue, 0x4A), 999) : null);
            t.setOnClickListener(v -> {
                if (value.equals(period)) {
                    return;
                }
                period = value;
                refresh(true);
            });
            LinearLayout.LayoutParams lp = ui.wrap();
            lp.rightMargin = ui.dp(8);
            row.addView(t, lp);
        }
        return row;
    }

    /** 设计稿分段标签的下划线：一条贴底的圆角短横。 */
    private android.graphics.drawable.Drawable underline(int color, int widthDp, int heightDp) {
        android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(ui.dp(1));
        android.graphics.drawable.LayerDrawable layer = new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[]{d});
        layer.setLayerSize(0, ui.dp(widthDp), ui.dp(heightDp));
        layer.setLayerGravity(0, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        return layer;
    }

    // ------------------------------------------------------------------
    // 今日数字
    // ------------------------------------------------------------------

    /**
     * 汇总卡：完全照 magpie 网页 Usage 页那个 2×2 网格。
     *
     * <pre>
     * ┌─────────────────┬─────────────────┐
     * │ Token           │ 请求            │
     * │ 92M             │ 877             │
     * │ 输入 1.1M · 输出246K │ 没有失败     │
     * │ 缓存 90M        │ 11 次重试后成功  │
     * │                 │ 24 次已取消      │
     * │                 │ ↑438 MB · ↓66 MB│
     * ├─────────────────┼─────────────────┤
     * │ 费用            │ 缓存命中率       │
     * │ ≈ $0.078+       │ 87.1%           │
     * │ 565 次未计价     │ 1 个未计入 ▬▬▬  │
     * ├─────────────────┴─────────────────┤
     * │ 输出速度                          │
     * │ 176 token/秒  344 次计时           │
     * │ 首字平均 5.8 秒 · 546 次计时        │
     * └───────────────────────────────────┘
     * </pre>
     */
    private View heroCard(JSONObject usage) {
        long in = NativeData.lng(usage, "input");
        long out = NativeData.lng(usage, "output");
        long cacheRead = NativeData.lng(usage, "cache_read");
        long cacheWrite = NativeData.lng(usage, "cache_write");
        long calls = NativeData.num(usage, "calls");
        long errors = NativeData.num(usage, "errors");
        long retried = NativeData.num(usage, "retried");
        long canceled = NativeData.num(usage, "canceled");
        long upBytes = NativeData.lng(usage, "up_bytes");
        long downBytes = NativeData.lng(usage, "down_bytes");
        double cost = NativeData.dec(usage, "cost");
        long unpriced = NativeData.num(usage, "unpriced");
        long unknownCalls = NativeData.num(usage, "cache_unknown_calls");
        double hit = NativeData.cacheHit(usage, usage);
        long timed = NativeData.num(usage, "timed");
        long ttftMs = NativeData.num(usage, "ttft_ms");
        long decodeMs = NativeData.num(usage, "decode_ms");
        long decodeOut = NativeData.lng(usage, "decode_out");
        long total = in + out + cacheRead + cacheWrite;

        // 仪器盘：一屏只留一个主读数，其余降级成小读数块（设计稿 Figure / Readout）
        if (ui.style.console) {
            return consoleHero(in, out, cacheRead, cacheWrite, calls, errors, retried,
                    canceled, upBytes, downBytes, cost, unpriced, unknownCalls, hit,
                    timed, ttftMs, decodeMs, decodeOut, total);
        }

        // 设计稿：2×2 独立发光卡片，每张卡一个大数字 + 一句副文，卡片之间有间隙
        if (ui.design) {
            return designHero(in, out, cacheRead, cacheWrite, calls, errors, retried,
                    canceled, upBytes, downBytes, cost, unpriced, unknownCalls, hit,
                    timed, ttftMs, decodeMs, decodeOut, total, medianSpeed(usage));
        }

        LinearLayout card = ui.cardWithMargin();
        card.setPadding(0, 0, 0, 0);

        // ---- 第一行：Token | 请求 ----
        LinearLayout row1 = ui.row();
        row1.setLayoutParams(ui.matchWrap(0));
        row1.addView(cell("Token", NativeData.tokens(total), null, null,
                splitLine(in, out, cacheRead, cacheWrite), M3.ON_SURFACE, 1f, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // 请求列：走同一套 cell()，↑↓ 作为「数字右侧角标」——就是老版本 designCell
        // 的位置和做法（bigNum 自带 autoSize、角标 maxLines(2)）。
        // 两列结构同构，大数字必然对齐；小屏/大字体也不会和别的元素重叠。
        StringBuilder reqNotes = new StringBuilder();
        if (errors == 0) {
            reqNotes.append("没有失败");
        } else {
            reqNotes.append(errors).append(" 次失败 · 成功 ")
                    .append(NativeData.percent(calls > 0 ? (calls - errors) * 100.0 / calls : 100));
        }
        if (retried > 0) {
            reqNotes.append("\n").append(retried).append(" 次重试后成功");
        }
        if (canceled > 0) {
            reqNotes.append("\n").append(canceled).append(" 次已取消");
        }
        StringBuilder corner = new StringBuilder();
        if (upBytes > 0) {
            corner.append("↑ ").append(NativeData.bytes(upBytes));
        }
        if (downBytes > 0) {
            if (corner.length() > 0) {
                corner.append('\n');
            }
            corner.append("↓ ").append(NativeData.bytes(downBytes));
        }
        LinearLayout reqCell = cell("请求", NativeData.count(calls),
                reqNotes.toString(), corner.toString(), M3.ON_SURFACE);
        if (errors > 0) {
            // 有失败时把副文染红：cell 内部默认用 ON_SURFACE_VARIANT
            int n = reqCell.getChildCount();
            if (n > 0) {
                View last = reqCell.getChildAt(n - 1);
                if (last instanceof TextView) {
                    ((TextView) last).setTextColor(ui.col(M3.ERROR));
                }
            }
        }
        row1.addView(reqCell, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(row1);
        card.addView(ui.divider());

        // ---- 第二行：费用 | 缓存命中率 ----
        LinearLayout row2 = ui.row();
        String costStr = NativeData.cost(cost);
        // 「<$0.01」本身已经表示约等，不再叠 ≈；未计价次数在副文里说，数字后不加「+」
        String costText = costStr;
        LinearLayout costCell = cell("费用", costText, null, null, null,
                M3.TERTIARY, 1f, true);
        if (unpriced > 0) {
            costCell.addView(note(unpriced + " 次调用未计价", M3.ON_SURFACE_VARIANT));
        }
        row2.addView(costCell, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout hitCell = cell("缓存命中率", NativeData.percent(hit), null, null, null,
                M3.ON_SURFACE, 1f, true);
        if (unknownCalls > 0) {
            hitCell.addView(note(unknownCalls + " 个请求未计入：其服务商不统计缓存",
                    M3.ON_SURFACE_VARIANT));
        }
        LinearLayout barWrap = ui.column();
        barWrap.setLayoutParams(wrap());
        barWrap.addView(ui.quotaBar(hit));
        hitCell.addView(barWrap);
        row2.addView(hitCell, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(row2);
        card.addView(ui.divider());

        // ---- 实时输出（原版主题是一整张大卡，这里是内联一块，前后加分隔线）----
        card.addView(ui.divider());
        card.addView(liveCard());
        card.addView(ui.divider());

        // ---- 第三行：输出速度 ----
        LinearLayout speed = cell("输出速度", null, null, null, null,
                M3.ON_SURFACE, 1f, false);
        LinearLayout line = ui.row();
        line.setGravity(android.view.Gravity.BOTTOM);
        line.setLayoutParams(ui.matchWrap(2));
        // 两个数并排：
        //   实际 = decode_out/decode_ms（含思考、工具等待、首字等待的全程平均）
        //   理论 = 每条回复自身速度的中位数（magpie 网页的口径，纯生成阶段）
        double speedActual = decodeMs > 0 ? decodeOut * 1000.0 / decodeMs : 0;
        double speedMedian = medianSpeed(usage);
        line.addView(ui.bigNum(speedOf(speedActual)));
        TextView unit = ui.text(" token/秒", Ui.SP_BODY, M3.ON_SURFACE_VARIANT, false);
        LinearLayout.LayoutParams ulp = ui.wrap();
        ulp.bottomMargin = ui.dp(4);
        line.addView(unit, ulp);
        long decodeN = NativeData.lng(usage, "decode_n");
        if (decodeN > 0) {
            TextView cnt = ui.text("  " + decodeN + " 次计时", Ui.SP_CAPTION,
                    M3.ON_SURFACE_VARIANT, false);
            LinearLayout.LayoutParams clp = ui.wrap();
            clp.bottomMargin = ui.dp(4);
            line.addView(cnt, clp);
        }
        speed.addView(line);
        // 两个峰值的说明行
        LinearLayout dual = ui.row();
        dual.setGravity(android.view.Gravity.CENTER_VERTICAL);
        dual.setPadding(0, ui.dp(8), 0, 0);
        TextView labActual = ui.text("实际峰值 " + speedOf(speedActual), 11.5f,
                M3.ON_SURFACE_VARIANT, false);
        dual.addView(labActual, ui.weight(1));
        TextView labPeak = ui.text("理论峰值 " + (speedMedian > 0 ? speedOf(speedMedian) : "—"),
                11.5f, M3.PRIMARY, false);
        dual.addView(labPeak);
        speed.addView(dual);

        StringBuilder ttft = new StringBuilder();
        if (timed > 0) {
            ttft.append("首字平均 ").append(NativeData.ms(ttftMs / Math.max(1, timed)))
                    .append(" · ").append(timed).append(" 次计时");
        } else {
            ttft.append("没有计时数据");
        }
        speed.addView(note(ttft.toString(), M3.ON_SURFACE_VARIANT));
        card.addView(speed);
        return card;
    }

    /**
     * 设计稿版汇总：2×2 独立发光卡片。
     *
     * <p>跟网页版不同：网页是一个大卡用分割线分节，设计稿是四张独立的
     * 玻璃卡片，每张卡里「标签 + 大号无衬线数字 + 副文」三层，卡片之间
     * 有间隙、靠青色描边和阴影分层。信息保留全量，只是拆成四张。
     */
    /**
     * 仪器盘版概览：一块主读数 + 一组小读数。
     *
     * <p>为什么不再用「四张同构大数字卡」：四张一样大的卡、四个一样粗的数字，
     * 正是最典型的那种生成式仪表盘——读者拿不到优先级，眼睛也没有落点。
     * 设计稿（Mint Aperture）的规矩是「一屏只有一个 Figure，其余都是 Readout」，
     * 所以这里把「请求数」提成唯一的大数字，Token / 费用 / 命中率全部降成
     * 标签在上、等宽读数在下的小块，用发丝线分格。
     */
    private View consoleHero(long in, long out, long cacheRead, long cacheWrite,
                             long calls, long errors, long retried, long canceled,
                             long upBytes, long downBytes, double cost, long unpriced,
                             long unknownCalls, double hit, long timed, long ttftMs,
                             long decodeMs, long decodeOut, long total) {
        LinearLayout card = ui.cardWithMargin();

        // ---- 主读数：请求数 ----
        android.widget.TextView eyebrow = ui.text("请求数", Ui.SP_TINY, M3.ON_SURFACE_VARIANT, false);
        eyebrow.setTypeface(android.graphics.Typeface.create("sans-serif-medium",
                android.graphics.Typeface.NORMAL));
        eyebrow.setLetterSpacing(0.06f);
        card.addView(eyebrow);

        android.widget.TextView figure = ui.text(NativeData.count(calls),
                ui.style.bigNum, M3.ON_SURFACE, false);
        figure.setTypeface(android.graphics.Typeface.create("monospace",
                android.graphics.Typeface.NORMAL));
        figure.setLetterSpacing(-0.02f);
        figure.setSingleLine(true);
        figure.setMaxLines(1);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.topMargin = ui.dp(8);
        card.addView(figure, flp);

        // 主读数下面那行等宽说明，就是设计稿里的 EXIF 行
        StringBuilder exif = new StringBuilder();
        exif.append("成功 ").append(NativeData.percent(
                calls > 0 ? (calls - errors) * 100.0 / calls : 100));
        if (errors > 0) {
            exif.append(" · 失败 ").append(errors);
        }
        if (retried > 0) {
            exif.append(" · 重试 ").append(retried);
        }
        if (canceled > 0) {
            exif.append(" · 取消 ").append(canceled);
        }
        android.widget.TextView exifView = ui.text(exif.toString(), 11.5f,
                errors > 0 ? M3.ERROR : M3.ON_SURFACE_VARIANT, false);
        exifView.setTypeface(android.graphics.Typeface.create("monospace",
                android.graphics.Typeface.NORMAL));
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        elp.topMargin = ui.dp(8);
        card.addView(exifView, elp);

        StringBuilder traffic = new StringBuilder();
        if (upBytes > 0) {
            traffic.append("↑ ").append(NativeData.bytes(upBytes));
        }
        if (downBytes > 0) {
            if (traffic.length() > 0) {
                traffic.append("   ");
            }
            traffic.append("↓ ").append(NativeData.bytes(downBytes));
        }
        if (traffic.length() > 0) {
            android.widget.TextView tv = ui.text(traffic.toString(), 11.5f, M3.OUTLINE, false);
            tv.setTypeface(android.graphics.Typeface.create("monospace",
                    android.graphics.Typeface.NORMAL));
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.topMargin = ui.dp(4);
            card.addView(tv, tlp);
        }

        // ---- 实时输出（内联，不套卡片）----
        card.addView(liveCard());
        card.addView(ui.hairline());

        // ---- 读数组：2 列 × 3 行，发丝线分格 ----
        LinearLayout grid = new LinearLayout(host);
        grid.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        glp.topMargin = ui.dp(16);
        card.addView(grid, glp);

        grid.addView(consoleReadoutRow(
                ui.readout("Token 用量", NativeData.tokens(total)),
                ui.readout("费用", NativeData.cost(cost))));
        grid.addView(ui.hairline());
        grid.addView(consoleReadoutRow(
                ui.readout("输入", NativeData.tokens(in)),
                ui.readout("输出", NativeData.tokens(out))));
        grid.addView(ui.hairline());
        String hitText = unknownCalls > 0
                ? NativeData.percent(hit) : NativeData.percent(hit);
        grid.addView(consoleReadoutRow(
                ui.readout("缓存命中", hitText),
                ui.readout("输出速度", speedOf(decodeOut, decodeMs))));

        return card;
    }

    /** 输出速度读数：0 表示没有计时数据。 */
    /**
     * 纯生成速度：复刻 magpie 网页的算法。
     *
     * <p>网页不是拿 decode_out / decode_ms 算平均，而是取**每条回复自身速度的中位数**
     * （rates.s 直方图，bin 号对应 1.02^(bin-399.5) tok/s）。这样「先卡两分钟再
     * 一口气吐完」那种被拉长的样本不会把平均数拖低。
     *
     * @return tok/s，0 表示没有可用的计时数据
     */
    static double medianSpeed(org.json.JSONObject usage) {
        try {
            org.json.JSONObject rates = usage == null ? null : usage.optJSONObject("rates");
            org.json.JSONObject hist = rates == null ? null : rates.optJSONObject("s");
            if (hist != null) {
                java.util.List<Integer> bins = new java.util.ArrayList<>();
                java.util.Iterator<String> it = hist.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    int b;
                    try {
                        b = Integer.parseInt(k);
                    } catch (NumberFormatException e) {
                        continue;
                    }
                    int c = hist.optInt(k, 0);
                    for (int j = 0; j < c; j++) {
                        bins.add(b);
                    }
                }
                if (bins.size() > 1) {
                    java.util.Collections.sort(bins);
                    int n = bins.size();
                    double v1 = Math.pow(1.02, bins.get((n - 1) >> 1) - 399.5);
                    double v2 = Math.pow(1.02, bins.get(n >> 1) - 399.5);
                    return (v1 + v2) / 2.0;
                }
            }
            double tps = usage == null ? 0 : usage.optDouble("tps", 0);
            if (tps > 0) {
                return tps;
            }
            long decodeMs = usage == null ? 0 : NativeData.num(usage, "decode_ms");
            long decodeOut = usage == null ? 0 : NativeData.lng(usage, "decode_out");
            if (decodeMs > 0 && decodeOut > 0) {
                return decodeOut * 1000.0 / decodeMs;
            }
        } catch (Throwable ignored) {
        }
        return 0;
    }

    private static String speedOf(long decodeOut, long decodeMs) {
        if (decodeMs <= 0 || decodeOut <= 0) {
            return "—";
        }
        return speedOf(decodeOut * 1000.0 / decodeMs);
    }

    /** 速度数值转文本：≥100 取整，其余一位小数；0 显示破折号。 */
    private static String speedOf(double v) {
        if (v <= 0) {
            return "—";
        }
        return v >= 100 ? String.valueOf(Math.round(v))
                : String.format(java.util.Locale.US, "%.0f", v);
    }

    private LinearLayout consoleReadoutRow(View left, View right) {
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, ui.dp(12), 0, ui.dp(12));
        row.addView(left, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(right, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }

    private View designHero(long in, long out, long cacheRead, long cacheWrite,
                            long calls, long errors, long retried, long canceled,
                            long upBytes, long downBytes, double cost, long unpriced,
                            long unknownCalls, double hit, long timed, long ttftMs,
                            long decodeMs, long decodeOut, long total,
                            double medianTps) {
        LinearLayout grid = ui.column();
        grid.setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(4));

        LinearLayout row1 = ui.row();
        LinearLayout.LayoutParams r1lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        r1lp.bottomMargin = ui.dp(12);
        row1.setLayoutParams(r1lp);

        row1.addView(designCell("Token 用量", NativeData.tokens(total),
                (CharSequence) splitLine(in, out, cacheRead, cacheWrite)), designCellLp());

        // 请求卡：失败红 / 重试绿 / 取消黄 分色，流量在数字右侧竖排
        // 请求数量：大数字独占整行；流量角标放卡片底部右对齐
        row1.addView(designCell("请求数量", NativeData.count(calls),
                coloredNotes(errors, calls, retried, canceled),
                trafficCorner(upBytes, downBytes)),
                designCellLp(true));
        grid.addView(row1);

        LinearLayout row2 = ui.row();
        LinearLayout.LayoutParams r2lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        r2lp.bottomMargin = ui.dp(12);
        row2.setLayoutParams(r2lp);
        String costStr = NativeData.cost(cost);
        // 「<$0.01」本身已经表示约等，不再叠 ≈；未计价次数在副文里说，数字后不加「+」
        String costText = costStr;
        row2.addView(designCell("费用", costText,
                unpriced > 0 ? unpriced + " 次调用未计价" : "模型调用费用"), designCellLp());

        String hitNote = unknownCalls > 0
                ? unknownCalls + " 个未计入"
                : "节省 " + NativeData.count(Math.round(hit * calls / 100.0)) + " 次请求";
        row2.addView(designCell("缓存命中率", NativeData.percent(hit), hitNote),
                designCellLp(true));
        grid.addView(row2);

        // 主数字 = 实际峰值（全程平均，含思考/工具/首字等待）
        double speedVal = decodeMs > 0 ? decodeOut * 1000.0 / decodeMs : 0;
        String speedText = speedOf(speedVal);
        StringBuilder ttft = new StringBuilder();
        if (timed > 0) {
            ttft.append("首字平均 ").append(NativeData.ms(ttftMs / Math.max(1, timed)))
                    .append(" · ").append(timed).append(" 次计时");
        } else {
            ttft.append("没有计时数据");
        }

        // 「实时输出」卡：正在生成的那条回答的模型 / 速度 / 首字 / 推理档位。
        // 插在「输出速度」（历史平均）上面——一个是此刻，一个是这段时期的均值，
        // 放一起才读得懂差别。
        grid.addView(liveCard());

        LinearLayout speedCard = designSpeedCard(speedVal, medianTps, ttft.toString());
        LinearLayout.LayoutParams scp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        // 和上面第二行卡片拉开距离，别贴死
        scp.topMargin = ui.dp(12);
        speedCard.setLayoutParams(scp);
        grid.addView(speedCard);
        return grid;
    }

    /**
     * 「实时输出」卡：单独一个实例，反复渲染复用，不重建长轮询。
     *
     * <p>复用的 View 必须先从前一个父容器摘掉：页面重装配时 {@code content.removeAllViews()}
     * 只摘掉外层，{@code liveOut.view()} 的 parent 还挂在被丢弃的那棵树里，
     * 直接 {@code addView} 会抛「The specified child already has a parent」（用户实测闪退）。
     */
    private View liveCard() {
        if (liveOut != null) {
            View v = liveOut.view();
            ViewGroup p = (ViewGroup) v.getParent();
            if (p != null) {
                p.removeView(v);
            }
        }
        if (liveOut == null) {
            liveOut = new LiveOutput(host, ui, ui.design);
            // 页面重新装配（切周期/筛选/下拉刷新）后如果仍挂在当前 tab，接上长轮询。
            // 判 isAttached() 而不是 painted：首次装配时 painted 还是 false，
            // 那样会漏掉启动；而已经切走的页面（attached=false）又不该被重新拉起。
            if (isAttached()) {
                liveOut.start();
            }
        }
        return liveOut.view();
    }

    @Override
    void onAttach() {
        super.onAttach();
        if (liveOut != null) {
            liveOut.start();
        }
    }

    @Override
    void onDetach() {
        super.onDetach();
        // 切走 tab 或 App 退后台：长轮询立刻断，不做无谓唤醒
        if (liveOut != null) {
            liveOut.stop();
        }
    }

    /** 设计稿单张数据卡的布局参数。 */
    private LinearLayout.LayoutParams designCellLp() {
        return designCellLp(false);
    }

    /** 设计稿单张数据卡的布局参数，last=是否最后一张（右边留白）。 */
    private LinearLayout.LayoutParams designCellLp(boolean last) {
        // 高度 MATCH_PARENT：同一行的两张卡等高对齐（请求卡副文多，
        // Token 卡跟着拉伸到一样高，不会一高一矮）
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        if (!last) {
            lp.rightMargin = ui.dp(12);
        }
        return lp;
    }

    /**
     * 设计稿风格的「输出速度」卡：两行同样字号的粗体大数字，各带一行说明。
     *
     * <pre>
     * 输出速度
     * 78 token/秒            ← 实际平均峰值（全程平均）
     * 实际平均峰值
     * 143 token/秒           ← 理论峰值（纯生成阶段中位数）
     * 理论峰值
     * </pre>
     *
     * <p>为什么不用 {@link #designCell}：那张卡只有一个大数字，第二个数只能挤进副文小字，
     * 用户读不出来是两个口径。这里两行同权，各自都是可读的大字。
     */
    private LinearLayout designSpeedCard(double actual, double median, CharSequence sub) {
        LinearLayout box = ui.card();
        box.setPadding(ui.dp(20), ui.dp(16), ui.dp(20), ui.dp(16));
        box.setGravity(Gravity.START);

        TextView title = ui.text("输出速度", Ui.SP_BODY_LG, M3.ON_SURFACE_VARIANT, false);
        title.setSingleLine(true);
        box.addView(title);

        // ---- 第一组：实际平均峰值 ----
        box.addView(speedNumberRow(actual));
        TextView lab1 = ui.text("实际平均峰值", Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
        lab1.setLayoutParams(ui.matchWrap(1));
        box.addView(lab1);

        // ---- 第二组：理论峰值 ----
        LinearLayout.LayoutParams n2lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        n2lp.topMargin = ui.dp(12);
        TextView num2 = speedNumberRow(median);
        num2.setLayoutParams(n2lp);
        box.addView(num2);
        TextView lab2 = ui.text("理论峰值", Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
        lab2.setLayoutParams(ui.matchWrap(1));
        box.addView(lab2);

        // ---- 底部说明（首字 / 计时次数）----
        if (sub != null && sub.length() > 0) {
            TextView s = ui.text(sub.toString(), 11.5f, M3.ON_SURFACE_VARIANT, false);
            s.setLineSpacing(ui.dp(2), 1f);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = ui.dp(12);
            box.addView(s, slp);
        }
        return box;
    }

    /**
     * 一行速度读数：<b>整串</b>「数值 token/秒」交给 {@link Ui#bigNum}。
     *
     * <p>这就是 1.8.302 里 designCell 的做法（当时是 speedText + " token/秒" 一起传进去），
     * 数字和单位本来就是同一段粗体文本。拆成两个 View 反而要额外处理字号和字重。
     */
    private TextView speedNumberRow(double v) {
        return ui.bigNum(speedOf(v) + " token/秒");
    }

    /** 设计稿单张数据卡：标签 + 大号无衬线数字 + 副文，独立发光卡片。 */
    private LinearLayout designCell(CharSequence title, String big, CharSequence sub) {
        return designCell(title, big, sub, null);
    }

    /**
     * 设计稿单张数据卡：标签 + 大号无衬线数字 + 副文，独立发光卡片。
     *
     * @param corner 右上角角标小字（如上下行流量），可为 null
     */
    private LinearLayout designCell(CharSequence title, String big, CharSequence sub,
                                    String corner) {
        LinearLayout box = ui.card();
        box.setPadding(ui.dp(20), ui.dp(16), ui.dp(20), ui.dp(16));
        box.setGravity(Gravity.START);

        // 标题行：左边标签
        TextView t = ui.text(title.toString(), 13, M3.ON_SURFACE_VARIANT, false);
        t.setSingleLine(true);
        box.addView(t);

        // 数字行：左边大数字（自动缩字号/省略，绝不压到右侧角标），右边可选流量角标
        LinearLayout numRow = ui.row();
        numRow.setClipChildren(true);
        numRow.setClipToPadding(true);
        // 字号和等宽跟随主题（经典 30sp 无衬线 / 紧凑 28sp tnum）
        TextView v = ui.bigNum(big);
        v.setSingleLine(true);
        v.setMaxLines(1);
        try {
            // 数字太长时自动缩字号（18sp~主题字号），保证不越界、不压角标
            int maxSp = Math.max(20, Math.round(v.getTextSize()
                    / host.getResources().getDisplayMetrics().scaledDensity));
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                v.setAutoSizeTextTypeUniformWithConfiguration(20, maxSp, 1,
                        android.util.TypedValue.COMPLEX_UNIT_SP);
            }
        } catch (Throwable ignored) {
        }
        numRow.addView(v, ui.weight(1));
        // 流量角标：贴在大数字右侧、垂直居中，不额外占高度
        if (corner != null && !corner.isEmpty()) {
            TextView cv = ui.text(corner, SIDE_CORNER_SP, M3.ON_SURFACE_VARIANT, false);
            cv.setMaxLines(2);
            cv.setLineSpacing(ui.dp(1), 1f);
            cv.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            cv.setSingleLine(false);
            LinearLayout.LayoutParams clp2 = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp2.leftMargin = ui.dp(8);
            numRow.addView(cv, clp2);
        }
        LinearLayout.LayoutParams nrlp = ui.matchWrap(6);
        box.addView(numRow, nrlp);

        TextView s = new TextView(host);
        s.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, ui.spPx(11.5f));
        s.setTextColor(ui.col(M3.ON_SURFACE_VARIANT));
        s.setText(sub);
        s.setLineSpacing(ui.dp(2), 1f);
        // 副文三行（失败/重试/取消各一行），放不下才省略
        s.setMaxLines(3);
        s.setEllipsize(android.text.TextUtils.TruncateAt.END);

        // 副文只放副文。流量挪到「大数字那一行」的右侧（见上面的 numRow）：
        // 数字行本来就高（约 40sp），塞两行 10sp 流量不会增加任何高度，
        // 从此不再出现「卡片被流量拉长」的问题。
        box.addView(s);
        return box;
    }

    /** 副文着色片段：失败红 / 重试绿 / 取消黄。流量放标题行角标，不在这里。 */
    private CharSequence coloredNotes(long errors, long calls, long retried, long canceled) {
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder();

        android.text.style.CharacterStyle errStyle = new android.text.style.ForegroundColorSpan(
                ui.col(M3.ERROR));
        android.text.style.CharacterStyle okStyle = new android.text.style.ForegroundColorSpan(
                ui.col(M3.TERTIARY));
        android.text.style.CharacterStyle warnStyle = new android.text.style.ForegroundColorSpan(
                ui.col(M3.QUOTA_WARN));
        android.text.style.CharacterStyle dimStyle = new android.text.style.ForegroundColorSpan(
                ui.col(M3.ON_SURFACE_VARIANT));

        Runnable sep = () -> {
            if (sb.length() > 0) {
                sb.append("\n");
            }
        };

        // 第一行：失败 / 成功率
        int st = sb.length();
        if (errors == 0) {
            sb.append("没有失败");
            sb.setSpan(okStyle, st, sb.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        } else {
            String fail = errors + " 次失败";
            sb.append(fail);
            sb.setSpan(errStyle, st, sb.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            st = sb.length();
            String ok = " · 成功 " + NativeData.percent(
                    calls > 0 ? (calls - errors) * 100.0 / calls : 100);
            sb.append(ok);
            sb.setSpan(okStyle, st, sb.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }

        // 第二行：重试后成功（绿）
        if (retried > 0) {
            sep.run();
            st = sb.length();
            sb.append(String.valueOf(retried)).append(" 次重试成功");
            sb.setSpan(okStyle, st, sb.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }

        // 第三行：已取消（黄）
        if (canceled > 0) {
            sep.run();
            st = sb.length();
            sb.append(String.valueOf(canceled)).append(" 次已取消");
            sb.setSpan(warnStyle, st, sb.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }

        return sb;
    }

    /** 请求卡大数字右侧的角标：竖排 ↑流量 / ↓流量。成功率只在有失败时出现在副文。 */
    private String trafficCorner(long upBytes, long downBytes) {
        if (upBytes + downBytes <= 0) {
            return null;
        }
        // D：紧凑写法（↑2.1G / ↓157K），比「↑ 2.1 GB」短一半，并排也不容易撞
        return "↑" + compactBytes(upBytes) + "\n↓" + compactBytes(downBytes);
    }

    /** 1024 进制紧凑字节：2.1G / 157K / 44M */
    private static String compactBytes(long b) {
        if (b <= 0) {
            return "0";
        }
        String[] u = {"B", "K", "M", "G", "T"};
        double v = b;
        int i = 0;
        while (v >= 1024 && i < u.length - 1) {
            v /= 1024;
            i++;
        }
        String s;
        if (i == 0) {
            return String.valueOf((long) v);
        } else if (v >= 10) {
            s = String.format(java.util.Locale.US, "%.0f", v);
        } else {
            s = String.format(java.util.Locale.US, "%.1f", v);
        }
        if (s.endsWith(".0")) {
            s = s.substring(0, s.length() - 2);
        }
        return s + u[i];
    }

    /**
     * B：按「真实文字宽度」判断副文与流量能否并排。
     *
     * <p>之前用「字体倍率 > 1.1」猜的，窄屏但字体正常时猜错 → 重叠。
     * 这里直接量：副文最长行 + 流量最宽行 + 间距，是否放得进卡片内宽。
     * 量不准就返回 false（竖排），安全优先。
     */
    /** 并排时副文/流量的字号（比竖排小一号，换来不额外占行）。 */
    private static final float SIDE_SUB_SP = 10.5f, SIDE_CORNER_SP = 10f;

    private boolean canSideBySide(CharSequence sub, String corner) {
        try {
            int screenW = host.getResources().getDisplayMetrics().widthPixels;
            // 2 列网格：屏宽 - grid 左右 14dp - 卡间距 10dp，再减卡内左右 18dp
            int inner = (screenW - ui.dp(14) * 2 - ui.dp(10)) / 2 - ui.dp(18) * 2;
            if (inner <= 0) {
                return false;
            }
            android.graphics.Paint p = new android.graphics.Paint();
            // 并排时会用 10.5sp/10sp，这里按同字号量，避免「能放却判成放不下」
            p.setTextSize(ui.spPx(SIDE_SUB_SP));
            float maxSub = 0f;
            if (sub != null) {
                String[] ls = sub.toString().split("\n");
                for (int i = 0; i < ls.length; i++) {
                    maxSub = Math.max(maxSub, p.measureText(ls[i]));
                }
            }
            p.setTextSize(ui.spPx(SIDE_CORNER_SP));
            float cw = 0f;
            String[] cs = corner.split("\n");
            for (int i = 0; i < cs.length; i++) {
                cw = Math.max(cw, p.measureText(cs[i]));
            }
            return maxSub + cw + ui.dp(4) <= inner;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 「输入 1.1M · 输出 246K · 缓存 90M」那一行。 */
    private String splitLine(long in, long out, long cacheRead, long cacheWrite) {
        StringBuilder sb = new StringBuilder();
        sb.append("输入 ").append(NativeData.tokens(in));
        sb.append(" · 输出 ").append(NativeData.tokens(out));
        if (cacheRead + cacheWrite > 0) {
            sb.append(" · 缓存 ").append(NativeData.tokens(cacheRead + cacheWrite));
        }
        return sb.toString();
    }

    /**
     * 网格里的一格：小标题 + 大数字（可选）+ 说明行。
     *
     * @param title 小标题（Token / 请求 / 费用…）
     * @param big   大数字，null 就是只有标题和说明
     * @param split 标题下面那行拆分说明
     * @param value 大数字的颜色令牌
     * @param bold  大数字是否加粗（网页上 Token 和请求是粗的）
     */
    private LinearLayout cell(String title, String big, String unused1, String unused2,
                              String split, int value, float weight, boolean bold) {
        return cell(title, big, split, null, value);
    }

    /**
     * 数据格：标题 → 数字行（大数字 + 可选右侧角标）→ 副文。
     *
     * <p>**大数字一律走 {@link Ui#bigNum}**（老版本 designCell 的做法）：字号跟随主题，
     * 内部带 autoSizeTextType 自动缩字号，`maxLines(1)`；角标 maxLines(2)、副文
     * maxLines(3)+ellipsize。这样小屏、大字体、数字特别长（上百 M）都不会和
     * 相邻元素重叠——手写固定 30sp 的 TextView 一到别的手机上就会撑破。
     *
     * <p>两列用同一个方法构建，「标题→数字行」结构完全同构，大数字必然在同一水平线上。
     *
     * @param corner 数字右侧角标（如 ↑/↓ 流量），null = 不加
     */
    private LinearLayout cell(String title, String big, CharSequence sub, String corner,
                              int value) {
        LinearLayout box = ui.column();
        box.setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(16));
        box.addView(ui.text(title, Ui.SP_BODY, M3.ON_SURFACE_VARIANT, false));

        if (big != null) {
            LinearLayout numRow = ui.row();
            numRow.setGravity(Gravity.CENTER_VERTICAL);
            numRow.setClipChildren(true);
            numRow.setClipToPadding(true);
            TextView v = ui.bigNum(big);
            if (value != M3.ON_SURFACE) {
                v.setTextColor(ui.col(value));
            }
            numRow.addView(v, ui.weight(1));
            if (corner != null && !corner.isEmpty()) {
                TextView cv = ui.text(corner, Ui.SP_TINY, M3.ON_SURFACE_VARIANT, false);
                cv.setMaxLines(2);
                cv.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
                cv.setLineSpacing(ui.dp(1), 1f);
                LinearLayout.LayoutParams clp = ui.wrap();
                clp.leftMargin = ui.dp(8);
                numRow.addView(cv, clp);
            }
            box.addView(numRow, ui.matchWrap(4));
        }
        if (sub != null && sub.length() > 0) {
            box.addView(note(sub.toString(), M3.ON_SURFACE_VARIANT));
        }
        return box;
    }

    private TextView note(String text, int role) {
        TextView t = ui.text(text, Ui.SP_CAPTION, role, false);
        t.setLineSpacing(ui.dp(2), 1f);
        t.setLayoutParams(ui.matchWrap(4));
        return t;
    }

    private LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    /** 输入 / 输出 / 缓存 三段的细比例条。 */
    private View splitBar(long in, long out, long cacheRead, long cacheWrite) {
        LinearLayout bar = new LinearLayout(host);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        // 高度必须定死：里面的段是 MATCH_PARENT + weight，父高不定时
        // Android 会把它们量成整屏高（踩过一次）。
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(8));
        lp.topMargin = ui.dp(16);
        bar.setLayoutParams(lp);
        bar.setBackground(ui.round(ui.col(M3.SURFACE_CONTAINER_HIGHEST), 999));
        bar.setClipToOutline(true);

        long total = in + out + cacheRead + cacheWrite;
        if (total <= 0) {
            return bar;
        }
        addSegment(bar, cacheRead, total, M3.PRIMARY);
        addSegment(bar, in, total, M3.SECONDARY);
        addSegment(bar, cacheWrite, total, M3.TERTIARY);
        addSegment(bar, out, total, M3.OUTLINE);
        return bar;
    }

    private void addSegment(LinearLayout bar, long part, long total, int role) {
        if (part <= 0) {
            return;
        }
        View v = new View(host);
        v.setBackgroundColor(ui.col(role));
        float w = Math.max(0.02f, (float) part / total);
        bar.addView(v, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, w));
    }

    private View splitLegend(long in, long out, long cacheRead, long cacheWrite) {
        LinearLayout row = ui.row();
        LinearLayout.LayoutParams lp = ui.matchWrap();
        lp.topMargin = ui.dp(8);
        row.setLayoutParams(lp);
        row.addView(legend("缓存读", cacheRead, M3.PRIMARY), ui.weight(1));
        row.addView(legend("输入", in, M3.SECONDARY), ui.weight(1));
        row.addView(legend("缓存写", cacheWrite, M3.TERTIARY), ui.weight(1));
        row.addView(legend("输出", out, M3.OUTLINE), ui.weight(1));
        return row;
    }

    private View legend(String label, long value, int role) {
        LinearLayout box = ui.row();
        View dot = new View(host);
        dot.setBackground(ui.round(ui.col(role), 999));
        box.addView(dot, new LinearLayout.LayoutParams(ui.dp(7), ui.dp(7)));
        TextView t = ui.text(label + " " + NativeData.tokens(value), 10.5f,
                M3.ON_SURFACE_VARIANT, false);
        LinearLayout.LayoutParams lp = ui.wrap();
        lp.leftMargin = ui.dp(4);
        box.addView(t, lp);
        return box;
    }

    // ------------------------------------------------------------------
    // 趋势
    // ------------------------------------------------------------------

    private View trendCard(JSONObject usage) {
        LinearLayout card = ui.cardWithMargin();
        JSONArray series = NativeData.arr(usage, "series");
        String bucket = NativeData.str(usage, "bucket", "hour");

        LinearLayout head = ui.row();
        head.addView(Pastel.sectionHeader(host, ui, R.drawable.ic_chart_column,
                "用量趋势", Pastel.SAND, null), ui.weight(1));
        head.addView(ui.text("hour".equals(bucket) ? "按小时" : "按天",
                11.5f, M3.ON_SURFACE_VARIANT, false));
        card.addView(head);

        if (series.length() == 0) {
            // 空状态：照设计稿给一句友好的提示，而不是一行冷冰的「没有记录」
            TextView t = ui.text("这个周期还没有记录，去跟 agent 聊两句就有了。",
                    Ui.SP_BODY, M3.ON_SURFACE_VARIANT, false);
            t.setLayoutParams(ui.matchWrap(12));
            t.setLineSpacing(ui.dp(2), 1f);
            card.addView(t);
            return card;
        }

        int n = series.length();
        float[] values = new float[n];
        String[] labels = new String[n];
        long peak = 0;
        String peakLabel = "";
        long sum = 0;
        for (int i = 0; i < n; i++) {
            JSONObject p = NativeData.at(series, i);
            // 逐日累加，单日就可能上亿；用 num() 会 int 溢出变负数，走势图整条塌掉
            long tok = NativeData.lng(p, "input") + NativeData.lng(p, "output")
                    + NativeData.lng(p, "cache_read") + NativeData.lng(p, "cache_write");
            values[i] = tok;
            sum += tok;
            labels[i] = NativeData.str(p, "label", "");
            if (tok > peak) {
                peak = tok;
                peakLabel = labels[i];
            }
        }

        // 平滑波浪面积折线图（网页那种走势），不是柱状。
        Ui.AreaChart chart = ui.areaChart();
        chart.style(Pastel.fg(host, Pastel.SAND),
                ui.col(M3.OUTLINE_VARIANT),          // 网格虚线色
                ui.col(M3.ON_SURFACE_VARIANT),        // 刻度文字
                ui.col(M3.SURFACE_CONTAINER_LOWEST)); // 底色
        chart.setLayoutParams(ui.matchWrap(12));
        chart.setData(values, labels);
        final org.json.JSONArray ds = trendSeries;
        chart.setTooltipSource(i -> buildTrendRows(i, ds));
        chart.setHeaderText(i -> (i >= 0 && i < labels.length) ? labels[i] : "");
        card.addView(chart);

        LinearLayout foot = ui.row();
        foot.setLayoutParams(ui.matchWrap(8));
        foot.addView(ui.text("共 " + NativeData.tokens(sum) + " token", 11.5f,
                M3.ON_SURFACE_VARIANT, false), ui.weight(1));
        if (peak > 0) {
            foot.addView(ui.text("峰值 " + NativeData.tokens(peak)
                    + (peakLabel.isEmpty() ? "" : "（" + peakLabel + "）"),
                    11.5f, M3.ON_SURFACE_VARIANT, false));
        }
        card.addView(foot);
        return card;
    }

    // ------------------------------------------------------------------
    // 额度
    // ------------------------------------------------------------------

    private View quotaSection(JSONArray quotas) {
        LinearLayout wrap = ui.column();
        quotaBlock = wrap;

        boolean expanded = Collapse.expanded(host, "overview:quota", true);

        LinearLayout head = ui.row();
        head.setPadding(ui.dp(20), ui.dp(12), ui.dp(20), ui.dp(8));
        head.addView(Pastel.sectionHeader(host, ui, R.drawable.ic_circle_user_round,
                "账号额度", Pastel.LAVENDER, null), ui.weight(1));
        head.addView(ui.text(quotas.length() + " 个账号", 11,
                M3.ON_SURFACE_VARIANT, false));
        TextView arrow = ui.text("", Ui.SP_BODY, M3.ON_SURFACE_VARIANT, false);
        arrow.setGravity(android.view.Gravity.CENTER);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(ui.dp(22), ui.dp(22));
        alp.leftMargin = ui.dp(8);
        head.addView(arrow, alp);

        // 一张卡 = 一家供应商，卡上是这家的合计（余额去重相加 / 额度窗口按名字累加）。
        // 账号明细缩进一级放在下面，跟账号页是同一套台阶。
        Map<String, List<JSONObject>> byProvider = new LinkedHashMap<>();
        for (int i = 0; i < quotas.length(); i++) {
            JSONObject q = NativeData.at(quotas, i);
            if (q == null) {
                continue;
            }
            String p = NativeData.str(q, "provider", "?");
            List<JSONObject> list = byProvider.get(p);
            if (list == null) {
                list = new ArrayList<>();
                byProvider.put(p, list);
            }
            list.add(q);
        }

        LinearLayout cards = ui.column();
        for (Map.Entry<String, List<JSONObject>> e : byProvider.entrySet()) {
            cards.addView(providerQuotaCard(e.getKey(), e.getValue()));
        }

        Collapse.wire(host, head,
                new Collapse.Unit(arrow, cards, null, expanded), "overview:quota");
        wrap.addView(head);
        wrap.addView(cards);
        return wrap;
    }

    /**
     * 一家供应商一张卡：卡头写这家的合计，下面缩进列出每个账号。
     *
     * <p>合计就是「不用点开也知道这家还剩多少」：
     * <ul>
     *   <li>有余额 → 余额（共享账户去重，天枢 5 个 key 只算一次 $4.18）</li>
     *   <li>有额度窗口 → 按名字累加，优先显示叫 Total 的那个</li>
     *   <li>都没有 → 所有窗口里最紧的那个百分比</li>
     * </ul>
     */
    private View providerQuotaCard(String providerId, List<JSONObject> list) {
        LinearLayout card = ui.cardWithMargin();

        JSONObject first = list.get(0);
        String name = NativeData.str(first, "name", NativeData.pretty(providerId));
        String key = "overview:provquota:" + providerId;
        boolean expandedNow = Collapse.expanded(host, key, list.size() <= 1);

        LinearLayout head = ui.row();
        TextView arrow = ui.text("", Ui.SP_BODY, M3.ON_SURFACE_VARIANT, false);
        arrow.setGravity(Gravity.CENTER);
        head.addView(arrow, new LinearLayout.LayoutParams(ui.dp(22), ui.dp(22)));

        LinearLayout titleBox = ui.column();
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = ui.dp(4);
        head.addView(titleBox, tlp);

        TextView title = ui.text(name, Ui.SP_BODY_LG, M3.ON_SURFACE, true);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titleBox.addView(title);

        // 这家合计
        TextView total = ui.text(QuotaAgg.totalLine(list), 11.5f,
                M3.ON_SURFACE_VARIANT, false);
        total.setSingleLine(true);
        total.setEllipsize(android.text.TextUtils.TruncateAt.END);
        total.setLayoutParams(ui.matchWrap(3));
        titleBox.addView(total);

        // 合计后面挂一条进度条：**条走剩余**（剩余越多越满），颜色按剩余分四档
        double leftPct = QuotaAgg.headlineLeft(list);
        card.addView(head);
        if (leftPct >= 0) {
            card.addView(ui.quotaBar(leftPct));
        }

        // 二级：每个账号一行，缩进
        LinearLayout body = ui.column();
        body.setPadding(ui.dp(8), ui.dp(8), 0, 0);
        for (JSONObject q : list) {
            body.addView(accountLine(q));
        }
        Collapse.wire(host, head,
                new Collapse.Unit(arrow, body, null, expandedNow), key);
        card.addView(body);
        return card;
    }

    /** 概览页里的一个账号：一行名字 + 摘要，点开才露额度窗口。 */
    private View accountLine(JSONObject q) {
        String key = "acct:" + NativeData.str(q, "provider", "") + "|"
                + NativeData.str(q, "user", "") + "|"
                + NativeData.str(q, "alias", "");
        boolean expanded = Collapse.expanded(host, key, false);

        LinearLayout box = ui.column();
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = ui.dp(8);
        box.setLayoutParams(blp);

        String alias = NativeData.str(q, "alias", "");
        String user = NativeData.str(q, "user", "");
        String title = !alias.isEmpty() ? alias : !user.isEmpty() ? user : "账号";

        LinearLayout row = ui.row();
        TextView arrow = ui.text("", Ui.SP_TINY, M3.ON_SURFACE_VARIANT, false);
        arrow.setGravity(Gravity.CENTER);
        row.addView(arrow, new LinearLayout.LayoutParams(ui.dp(18), ui.dp(18)));

        TextView n = ui.text(title, Ui.SP_BODY, M3.ON_SURFACE, false);
        n.setSingleLine(true);
        n.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        nlp.leftMargin = ui.dp(2);
        row.addView(n, nlp);

        String err = NativeData.str(q, "error", "");
        if (!err.isEmpty()) {
            row.addView(ui.text("读不到", Ui.SP_CAPTION, M3.ERROR, false));
        } else {
            String balance = NativeData.str(q, "balance", "");
            double worst = accountTightest(q);
            if (!balance.isEmpty()) {
                row.addView(ui.text(balance, Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false));
            } else if (worst < 101) {
                row.addView(ui.textColor(NativeData.percent(worst) + " 剩余", 11.5f,
                        ui.quotaColor(worst), true));
            }
        }
        box.addView(row);

        LinearLayout detail = ui.column();
        detail.setPadding(ui.dp(20), ui.dp(4), 0, 0);
        JSONArray windows = NativeData.arr(q, "windows");
        for (int i = 0; i < windows.length(); i++) {
            JSONObject win = NativeData.at(windows, i);
            if (win != null) {
                detail.addView(windowBlock(win));
            }
        }
        if (!err.isEmpty()) {
            TextView e = ui.text(err, Ui.SP_CAPTION, M3.ERROR, false);
            e.setLayoutParams(ui.matchWrap(6));
            detail.addView(e);
        }

        Collapse.wire(host, row, new Collapse.Unit(arrow, detail, null, expanded), key);
        box.addView(detail);
        return box;
    }

    /** 一个账号最紧的那个窗口还剩多少（0..100），没有窗口返回 101。 */
    private double accountTightest(JSONObject q) {
        double worst = 101;
        JSONArray windows = NativeData.arr(q, "windows");
        for (int i = 0; i < windows.length(); i++) {
            JSONObject w = NativeData.at(windows, i);
            if (w == null || NativeData.flag(w, "unlimited")) {
                continue;
            }
            double left = 100 - Math.max(0, Math.min(100, NativeData.dec(w, "used")));
            if (left < worst) {
                worst = left;
            }
        }
        return worst;
    }

    private View windowBlock(JSONObject win) {
        LinearLayout box = ui.column();
        box.setLayoutParams(ui.matchWrap(10));

        String name = Zh.of(NativeData.str(win, "name", "额度"));
        String display = NativeData.str(win, "display", "");
        boolean unlimited = NativeData.flag(win, "unlimited");
        boolean text = NativeData.flag(win, "text");
        double used = NativeData.dec(win, "used");
        // magpie 的 remaining 字段几乎不出现在 JSON 里（它不 omitempty 但多数
        // 卡片不填）：真正的口径是 used 百分比，剩下 = 100 - used。
        double remaining = 100 - Math.max(0, Math.min(100, used));
        double amount = NativeData.dec(win, "amount");
        double limit = NativeData.dec(win, "limit");
        String unit = Zh.of(NativeData.str(win, "unit", ""));
        String reset = NativeData.str(win, "resetsAt", "");
        String runsOut = NativeData.str(win, "runsOutAt", "");

        LinearLayout head = ui.row();
        head.addView(ui.text(name, Ui.SP_BODY, M3.ON_SURFACE, false), ui.weight(1));
        String right;
        int color;
        if (unlimited) {
            right = "无限";
            color = ui.col(M3.TERTIARY);
        } else if (limit > 0) {
            // 与账号页一致：写「剩余 / 总额度」，条画已用。
            boolean showUnit = !unit.isEmpty() && !name.contains(unit);
            right = shortCount(Math.max(0, limit - amount)) + " / " + shortCount(limit)
                    + (showUnit ? " " + unit : "");
            color = ui.quotaColor(remaining);
        } else if (!display.isEmpty()) {
            right = display;
            color = ui.quotaColor(remaining);
        } else {
            right = NativeData.percent(remaining) + " 剩余";
            color = ui.quotaColor(remaining);
        }
        TextView r = ui.textColor(right, Ui.SP_CAPTION, color, true);
        r.setSingleLine(true);
        // 名字在前占位，数字太长就省略号，不硬撑破卡片
        r.setEllipsize(android.text.TextUtils.TruncateAt.END);
        head.addView(r);
        box.addView(head);

        if (!unlimited) {
            double usedPct = limit > 0
                    ? Math.max(0, Math.min(100, amount * 100.0 / limit))
                    : Math.max(0, Math.min(100, used));
            // 条走剩余：剩余越多越满，0 时缩成红点
            box.addView(ui.quotaBar(remaining));
        }

        StringBuilder sub = new StringBuilder();
        if (!reset.isEmpty()) {
            String u = NativeData.until(reset);
            if (!u.isEmpty()) {
                sub.append(u).append("重置");
            }
        }
        if (!runsOut.isEmpty()) {
            String u = NativeData.until(runsOut);
            if (!u.isEmpty()) {
                if (sub.length() > 0) {
                    sub.append(" · ");
                }
                sub.append("最晚的额度 ").append(u).append("过期");
            }
        }
        if (sub.length() > 0) {
            TextView s = ui.text(sub.toString(), 10.5f, M3.ON_SURFACE_VARIANT, false);
            s.setLayoutParams(ui.matchWrap(4));
            box.addView(s);
        }
        return box;
    }

    private String count(double v) {
        if (v == Math.rint(v)) {
            return String.valueOf((long) v);
        }
        return trim2(v);
    }

    /** 大数缩写：200000000 → 200M（窄卡里必须缩，否则数字把标题顶没）。 */
    private String shortCount(double v) {
        long n = Math.round(v);
        if (n < 100_000) {
            return count(v);
        }
        return NativeData.tokens(n);
    }

    private static String trim2(double v) {
        String s = String.format(java.util.Locale.US, "%.2f", v);
        while (s.endsWith("0")) {
            s = s.substring(0, s.length() - 1);
        }
        if (s.endsWith(".")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }



    private View quotaEmpty(String why) {
        LinearLayout card = ui.cardWithMargin();
        quotaBlock = card;
        card.addView(ui.text("账号额度", Ui.SP_TITLE, M3.ON_SURFACE, true));
        TextView t = ui.text(why == null
                        ? "还没有登录任何账号，或者这个账号类型不给额度。"
                        : "额度读不到：" + why,
                Ui.SP_BODY, M3.ON_SURFACE_VARIANT, false);
        t.setLayoutParams(ui.matchWrap(8));
        t.setLineSpacing(ui.dp(2), 1f);
        card.addView(t);
        LinearLayout more = ui.actionButton(0, "去账号页看看", 0);
        more.setOnClickListener(v -> host.selectTab(NativeHome.TAB_ACCOUNTS, true));
        LinearLayout row = ui.row();
        row.setLayoutParams(ui.matchWrap(10));
        row.addView(more);
        card.addView(row);
        return card;
    }

    // ------------------------------------------------------------------
    // 网关
    // ------------------------------------------------------------------

    private View gatewayCard() {
        LinearLayout card = ui.cardWithMargin();
        LinearLayout head = ui.row();
        head.addView(Pastel.sectionHeader(host, ui, R.drawable.ic_server,
                "网关", Pastel.SKY, null), ui.weight(1));
        boolean ready = host.gatewayReady;
        head.addView(ui.pill(ready ? "运行中" : "未就绪",
                ready ? M3.TERTIARY_CONTAINER : M3.ERROR_CONTAINER,
                ready ? M3.ON_TERTIARY_CONTAINER : M3.ON_ERROR_CONTAINER));
        card.addView(head);

        String gw = "http://" + Prefs.browserHost(host) + ":"
                + GatewayService.gatewayPort(host) + "/v1";
        card.addView(kv("OpenAI 兼容", gw, () -> copy(gw)));
        card.addView(kv("网页界面", "http://127.0.0.1:"
                + GatewayService.webPort(host) + "/", this::openWeb));

        boolean lan = Prefs.lan(host);
        card.addView(kv("局域网", lan ? "已开启" : "仅本机", () -> host.startActivity(
                new android.content.Intent(host, SettingsActivity.class))));

        TextView note = ui.text("点地址复制。长按顶栏地址也能进网页界面。",
                Ui.SP_TINY, M3.ON_SURFACE_VARIANT, false);
        note.setLayoutParams(ui.matchWrap(10));
        card.addView(note);
        return card;
    }

    private View kv(String key, String value, Runnable tap) {
        LinearLayout row = ui.row();
        row.setLayoutParams(ui.matchWrap(7));
        row.setClickable(true);
        row.setOnClickListener(v -> {
            if (tap != null) {
                tap.run();
            }
        });
        TextView k = ui.text(key, Ui.SP_BODY, M3.ON_SURFACE_VARIANT, false);
        k.setLayoutParams(new LinearLayout.LayoutParams(ui.dp(88),
                ViewGroup.LayoutParams.WRAP_CONTENT));
        row.addView(k);
        TextView v = ui.text(value, Ui.SP_BODY, M3.ON_SURFACE, false);
        v.setSingleLine(true);
        v.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        row.addView(v, ui.weight(1));
        return row;
    }

    private void copy(String s) {
        android.content.ClipboardManager cm =
                (android.content.ClipboardManager) host.getSystemService(
                        android.content.Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(android.content.ClipData.newPlainText("magpie", s));
        }
        android.widget.Toast.makeText(host, "已复制 " + s,
                android.widget.Toast.LENGTH_SHORT).show();
    }

    private void openWeb() {
        host.startActivity(new android.content.Intent(host, MainActivity.class));
    }

    /** 为一个时间桶组装 tooltip 行：按模型 tokens 降序 + 合计行。 */
    private java.util.List<Ui.AreaChart.Row> buildTrendRows(int index,
                                                            org.json.JSONArray series) {
        java.util.List<Ui.AreaChart.Row> out = new java.util.ArrayList<>();
        if (series == null || index < 0 || index >= series.length()) {
            return out;
        }
        org.json.JSONObject bucket = NativeData.at(series, index);
        org.json.JSONObject by = NativeData.obj(bucket, "by");
        org.json.JSONObject models = by == null ? null : NativeData.obj(by, "model");
        if (models == null) {
            return out;
        }
        java.util.List<String> names = new java.util.ArrayList<>();
        java.util.Iterator<String> it = models.keys();
        while (it.hasNext()) {
            names.add(it.next());
        }
        java.util.Collections.sort(names, (a, b) -> Long.compare(
                NativeData.lng(models.optJSONObject(b), "tokens"),
                NativeData.lng(models.optJSONObject(a), "tokens")));
        int[] palette = {0xFF5B8DEF, 0xFF34C77B, 0xFFF5A524, 0xFFE85D75,
                0xFF9B6BFF, 0xFF2BB5C6, 0xFFD973B0, 0xFF8AA0B6};
        long sum = 0;
        int calls = 0;
        for (int i = 0; i < names.size(); i++) {
            org.json.JSONObject m = models.optJSONObject(names.get(i));
            if (m == null) {
                continue;
            }
            long tk = NativeData.lng(m, "tokens");
            int c = NativeData.num(m, "calls");
            sum += tk;
            calls += c;
            out.add(new Ui.AreaChart.Row(palette[i % palette.length], names.get(i),
                    NativeData.tokens(tk), c + " 个请求"));
        }
        out.add(new Ui.AreaChart.Row(0, "合计", NativeData.tokens(sum), calls + " 个请求"));
        return out;
    }
}
