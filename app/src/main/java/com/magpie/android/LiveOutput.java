package com.magpie.android;

import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 概览页的「实时输出」卡：正在生成的那条回答，现在用的是哪个模型、多快、首字多久、什么推理档位。
 *
 * <p><b>为什么单独做一个类</b>：数据来自 {@code /api/gateway/trace} 长轮询，和概览页
 * 原本的「读本地日志算用量」完全是两条路（一个是实时事件流，一个是历史聚合），
 * 混在 {@link NativePageOverview} 里会让那个本来就有 1500 行的类更难读。
 *
 * <p><b>功耗</b>（用户明确要求「后台不要频繁实时读取」）：
 * <ul>
 *   <li>网络请求只有一个：{@link TraceSource} 的长轮询。服务端会把请求挂住，
 *       最多 25 秒，有事件立刻回。所以空闲时也就 25 秒一次，不是秒级轮询。</li>
 *   <li>只有页面挂在前台 tab 上才跑（{@link #start()} 由 {@code onAttach} 调）。
 *       App 退到后台时 {@code NativeHome.onStop} 会对所有页调 {@code onDetach} →
 *       {@link #stop()}，长轮询直接断，一次唤醒都没有。</li>
 *   <li>「速度 / 已经答了几秒」这些每秒会变的东西用主线程 1 秒定时器**本地算**，
 *       不产生任何网络请求；而且只在真的有请求在生成时才开。</li>
 * </ul>
 */
final class LiveOutput {

    /** 没有请求在生成时，最多把卡片留在屏上的时间（之后回落成「空闲」）。 */
    private static final long IDLE_KEEP_MS = 3000;

    private final NativeHome host;
    private final Ui ui;
    /**
     * true = 自带卡片底板（玻璃 / 天光这类「四张独立卡」的主题）；
     * false = 只出内容，由调用方放进它已经在画的那张卡里。
     * 不能在这里套 ui.card() 塞进别的卡：那就是「卡片里再套卡片」。
     */
    private final boolean asCard;
    private final TraceSource source = new TraceSource();

    private LinearLayout root;
    private LinearLayout body;

    /** 最近一条还在生成的路由；null = 空闲。 */
    private JSONObject live;
    /** 收到这条路由的时刻，用于「已答 N 秒」。 */
    private long liveSince;
    /** 上一次收到事件时这条路由的 contentAt，用来判断是否还在出字。 */
    private long lastContentAt;

    private boolean running;
    private boolean attached = true;

    // 每秒刷新的只有数字，别每秒重建整棵树：结构只在「切到另一条请求 / 空闲↔忙碌」
    // 时重建，其余时候直接改那三个 TextView 的文字。
    private long builtForId = Long.MIN_VALUE;
    private boolean builtBusy = false;
    private TextView tvModel, tvEffort, tvSpeed, tvTtft, tvAnswered, tvTail;
    /** 标题行右侧的「并发：N」。空闲显示「并发：无」。 */
    private TextView tvRunning;
    /** 当前在跑的请求数（done=false），和其中「卡太久」的数量。 */
    private int runningCount, stuckCount;
    /**
     * 在跑请求的 id → 首次见到的时刻。
     *
     * <p>为什么不用「本批里数一下」：trace 是**增量**推送，每批只带有变化的 route。
     * 如果 A 批来了 2 条在跑的、B 批又来了 1 条新的，按批计数只会得到 1，把 2 覆盖掉。
     * 所以必须跨批维护集合：见到 done=false 就加入，见到 done=true 就移除。
     */
    private final java.util.Map<Long, Long> runningIds = new java.util.HashMap<>();

    /** 一条请求跑了超过这个时长还没结束，就当它卡住了（只提示，不做别的）。 */
    private static final long STUCK_MS = 300_000L;
    /** 正在呼吸的那个圆点（每次重建都是新 View，旧的要先停掉，否则动画挂在不存在的视图上）。 */
    private View pulseDot;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            render();
            if (running && attached && live != null) {
                host.postDelayed(this, 1000);
            }
        }
    };

    LiveOutput(NativeHome host, Ui ui, boolean asCard) {
        this.host = host;
        this.ui = ui;
        this.asCard = asCard;
        build();
    }

    View view() {
        return root;
    }

    /** 页面挂上前台 tab：开始长轮询。 */
    void start() {
        attached = true;
        if (running) {
            return;
        }
        running = true;
        source.start(host, new TraceSource.Sink() {
            @Override
            public void onTrace(JSONArray routes, JSONObject totals) {
                host.post(() -> accept(routes));
            }

            @Override
            public void onError(String why) {
                // 网关没起来：保留上一帧，别把卡片刷成空的
            }
        });
        host.postDelayed(ticker, 1000);
    }

    /** 页面离开（切 tab 或 App 退后台）：停长轮询，也停本地定时器。 */
    void stop() {
        attached = false;
        running = false;
        source.stop();
        host.cancel(ticker);
        Motion.stopPulse(pulseDot);
    }

    /**
     * 标题行右侧的并发读数。
     *
     * <p>取值来自 trace 里 {@code done=false} 的条数 —— 和「回答中/空闲」同一个判据。
     * 有请求卡超过 5 分钟会补一句，方便发现「看着在跑其实早死了」。
     */
    private String concurrencyText() {
        if (runningCount <= 0) {
            return "并发：无";
        }
        if (stuckCount > 0) {
            return "并发：" + runningCount + "（" + stuckCount + " 个超时）";
        }
        return "并发：" + runningCount;
    }

    /** 把一批路由并进来：留下最新那条「还没结束」的。 */
    private void accept(JSONArray routes) {
        if (routes == null || routes.length() == 0) {
            // 没有增量：可能只是超时回来，保持现状
            dropIfStale();
            return;
        }
        JSONObject best = null;
        long nowMs = System.currentTimeMillis();
        for (int i = 0; i < routes.length(); i++) {
            JSONObject r = routes.optJSONObject(i);
            if (r == null) {
                continue;
            }
            long rid = NativeData.lng(r, "id");
            if (rid <= 0) {
                continue;
            }
            if (NativeData.flag(r, "done")) {
                // 结束了：从在跑集合里移除
                runningIds.remove(rid);
                continue;
            }
            // 还在跑：登记首次见到的时间（用来判断卡住）
            if (!runningIds.containsKey(rid)) {
                runningIds.put(rid, nowMs);
            }
            // 取时间最新的一条（同一时刻可能并行多条会话）
            if (best == null
                    || rid > NativeData.lng(best, "id")) {
                best = r;
            }
        }
        recomputeConcurrency(nowMs);
        if (best != null) {
            long id = NativeData.lng(best, "id");
            if (live == null || NativeData.lng(live, "id") != id) {
                liveSince = System.currentTimeMillis();
            }
            live = best;
            lastContentAt = NativeData.lng(best, "contentAt");
            render();
            return;
        }
        dropIfStale();
    }

    /**
     * 按 runningIds 重算并发数与超时数。
     *
     * <p>顺手清掉「太久没消息」的登记：超过 10 分钟既没 done 也没新增量的 id，
     * 多半是那次请求的结束事件在断线期间丢了，留着会让并发数虚高。
     */
    private void recomputeConcurrency(long nowMs) {
        runningCount = 0;
        stuckCount = 0;
        java.util.Iterator<java.util.Map.Entry<Long, Long>> it =
                runningIds.entrySet().iterator();
        while (it.hasNext()) {
            java.util.Map.Entry<Long, Long> e = it.next();
            long seen = e.getValue() == null ? 0L : e.getValue();
            long age = nowMs - seen;
            if (age > 10 * 60_000L) {
                it.remove();
                continue;
            }
            runningCount++;
            if (age > STUCK_MS) {
                stuckCount++;
            }
        }
    }

    /** 手上这条如果已经结束、或者很久没更新了，回落成空闲。 */
    private void dropIfStale() {
        if (live == null) {
            // 手上没有「正在生成的回答」了，但别的会话可能还在跑：
            // 按运行集合重算（超过 10 分钟没消息的会被剔掉），不能直接清零。
            recomputeConcurrency(System.currentTimeMillis());
            render();
            return;
        }
        long contentAt = NativeData.lng(live, "contentAt");
        boolean hasContent = contentAt > 0;
        long since = hasContent ? contentAt : liveSince;
        if (System.currentTimeMillis() - since > IDLE_KEEP_MS) {
            live = null;
            lastContentAt = 0;
        }
        render();
    }

    // ------------------------------------------------------------------
    // 画
    // ------------------------------------------------------------------

    private void build() {
        root = ui.column();
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.bottomMargin = ui.dp(12);
        root.setLayoutParams(rlp);

        body = ui.column();
        root.addView(body, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        render();
    }

    /** 只刷新标题行右侧的并发读数，不动视图树。 */
    private void refreshConcurrency() {
        if (tvRunning == null) {
            return;
        }
        tvRunning.setText(concurrencyText());
        tvRunning.setTextColor(ui.col(runningCount > 0
                ? M3.ON_SURFACE_VARIANT : M3.OUTLINE));
    }

    private void render() {
        if (body == null) {
            return;
        }
        long id = live == null ? 0L : NativeData.lng(live, "id");
        boolean busy = live != null;
        // 并发读数每次都刷新（不重建 View，只改文字）
        refreshConcurrency();
        if (id == builtForId && busy == builtBusy) {
            // 同一条请求：只更新会变的数字，不动视图树
            updateValues();
            return;
        }
        builtForId = id;
        builtBusy = busy;
        tvModel = tvEffort = tvSpeed = tvTtft = tvAnswered = tvTail = null;
        Motion.stopPulse(pulseDot);
        pulseDot = null;
        body.removeAllViews();

        // 自带底板时用卡片；否则只出内容（调用方已经在画卡，套一层就是卡片套卡片）
        LinearLayout card;
        if (asCard) {
            card = ui.column();
            card.setBackground(ui.cardBg());
            int p = ui.dp(14);
            card.setPadding(p, p, p, p);
        } else {
            card = ui.column();
            int p = ui.dp(14);
            card.setPadding(p, 0, p, 0);
        }
        body.addView(card);
        // 自带底板才加下外边距；内联时由调用方的行距控制
        LinearLayout.LayoutParams rlp = (LinearLayout.LayoutParams) root.getLayoutParams();
        if (rlp != null) {
            rlp.bottomMargin = asCard ? ui.dp(12) : 0;
        }

        LinearLayout head = ui.row();
        head.setGravity(Gravity.CENTER_VERTICAL);
        // 整行往右挪一点，别贴着卡片左边
        head.setPadding(ui.dp(4), 0, 0, 0);
        // 标题左边的状态圆点。
        //
        // 呼吸动画会把它放大到 1.5 倍，如果直接按 7dp 摆放，放大后就压到右边
        // 的「实时输出」文字上（用户实测遮挡）。所以外面套一个 12dp 的定宽盒子，
        // 圆点居中放在里面 —— 放大到 10.5dp 仍然在盒子里，永远不越界、不挤文字。
        android.widget.FrameLayout dotBox = new android.widget.FrameLayout(host);
        View dot = new View(host);
        dot.setBackground(ui.round(ui.col(live != null ? M3.PRIMARY : M3.OUTLINE_VARIANT), 999));
        dotBox.addView(dot, new android.widget.FrameLayout.LayoutParams(
                ui.dp(7), ui.dp(7), Gravity.CENTER));
        LinearLayout.LayoutParams dbLp = new LinearLayout.LayoutParams(ui.dp(14), ui.dp(14));
        dbLp.gravity = Gravity.CENTER_VERTICAL;
        dbLp.rightMargin = ui.dp(4);
        head.addView(dotBox, dbLp);
        pulseDot = dot;
        if (live != null) {
            Motion.startPulse(dot);   // 有请求在生成：呼吸
        }

        TextView title = ui.text("实时输出", Ui.SP_BODY_LG, M3.ON_SURFACE, true);
        head.addView(title);

        if (live != null) {
            TextView badge = ui.text("回答中", Ui.SP_TINY, M3.ON_PRIMARY, true);
            badge.setBackground(ui.round(ui.col(M3.PRIMARY), 999));
            int px = ui.dp(7), py = ui.dp(2);
            badge.setPadding(px, py, px, py);
            LinearLayout.LayoutParams blp = ui.wrap();
            blp.leftMargin = ui.dp(8);
            head.addView(badge, blp);
        } else {
            TextView idle = ui.text("空闲", Ui.SP_TINY, M3.ON_SURFACE_VARIANT, false);
            LinearLayout.LayoutParams ilp = ui.wrap();
            ilp.leftMargin = ui.dp(8);
            head.addView(idle, ilp);
        }
        // 右侧「并发：N / 并发：无」：靠右贴边，状态实时跟着 trace 变
        head.addView(new View(host), new LinearLayout.LayoutParams(0, 1, 1f));
        tvRunning = ui.text(concurrencyText(), 10.5f,
                runningCount > 0 ? M3.ON_SURFACE_VARIANT : M3.OUTLINE, false);
        head.addView(tvRunning, ui.wrap());
        card.addView(head);

        if (live == null) {
            TextView hint = ui.text("经 agent 发出请求后，这里显示它正在用的模型、实时速度和首字时间。",
                    Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
            hint.setLineSpacing(ui.dp(2), 1f);
            hint.setLayoutParams(ui.matchWrap(6));
            card.addView(hint);
            return;
        }

        // ---- 模型 + 推理档位 ----
        String model = shortModel(NativeData.str(live, "served",
                NativeData.str(live, "model", "")));
        String effort = NativeData.effortLabel(live);

        LinearLayout modelRow = ui.row();
        modelRow.setGravity(Gravity.CENTER_VERTICAL);
        modelRow.setLayoutParams(ui.matchWrap(10));
        tvModel = ui.mono(model.isEmpty() ? "—" : model, 13, M3.ON_SURFACE);
        tvModel.setSingleLine(true);
        tvModel.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        modelRow.addView(tvModel, ui.weight(1));
        if (!effort.isEmpty()) {
            TextView ev = ui.text(effort, Ui.SP_TINY, M3.ON_SURFACE_VARIANT, false);
            ev.setBackground(ui.roundStroke(ui.col(M3.SURFACE_CONTAINER_HIGH), 999,
                    ui.col(M3.OUTLINE_VARIANT), 1f));
            int px = ui.dp(7), py = ui.dp(2);
            ev.setPadding(px, py, px, py);
            tvEffort = ev;
            LinearLayout.LayoutParams elp = ui.wrap();
            elp.leftMargin = ui.dp(8);
            modelRow.addView(ev, elp);
        }
        card.addView(modelRow);

        // ---- 三格读数：速度 / 首字 / 已答 ----
        long now = System.currentTimeMillis();
        long ttft = tryTtft(live);
        long speed = liveSpeed(live, now);
        long answeredSec = Math.max(0, (now - liveSince) / 1000);

        LinearLayout readouts = ui.row();
        readouts.setLayoutParams(ui.matchWrap(2));
        tvSpeed = stat(readouts, "当前速度",
                speed > 0 ? speed + " token/秒" : "—",
                speed > 0 ? M3.ON_SURFACE : M3.ON_SURFACE_VARIANT);
        tvTtft = stat(readouts, "首字时间",
                ttft > 0 ? NativeData.ms(ttft) : "等待中",
                ttft > 0 ? M3.ON_SURFACE : M3.ON_SURFACE_VARIANT);
        tvAnswered = stat(readouts, "已答",
                answeredSec + " 秒", M3.ON_SURFACE);
        card.addView(readouts);

        // ---- 底部一行：已收内容（字节 + 估算 token + 多久前出字） ----
        String tail = tailText(live, now);
        if (!tail.isEmpty()) {
            tvTail = ui.text(tail, Ui.SP_TINY, M3.ON_SURFACE_VARIANT, false);
            tvTail.setLayoutParams(ui.matchWrap(2));
            card.addView(tvTail);
        }
    }

    /** 同一条请求的每秒刷新：只改文字，不碰视图结构。 */
    private void updateValues() {
        if (live == null || tvSpeed == null) {
            return;
        }
        long now = System.currentTimeMillis();
        long ttft = tryTtft(live);
        long speed = liveSpeed(live, now);
        tvSpeed.setText(speed > 0 ? speed + " token/秒" : "—");
        tvTtft.setText(ttft > 0 ? NativeData.ms(ttft) : "等待中");
        tvAnswered.setText(Math.max(0, (now - liveSince) / 1000) + " 秒");
        if (tvTail != null) {
            // 整串重算，别在旧文字上做字符串手术（那版要考虑有没有前导 " · "、
            // 是不是正好只有时间那一段，条件绕且容易错）。这里只有两三个数，
            // 重算成本可以忽略。
            tvTail.setText(tailText(live, now));
        }
    }

    /** 卡片底部那行：`57.8 KiB · ≈ 319 token · 1 秒前出字`。 */
    private static String tailText(JSONObject route, long now) {
        StringBuilder tail = new StringBuilder();
        long bytes = NativeData.lng(route, "bytes");
        if (bytes > 0) {
            tail.append(bytes1024(bytes));
        }
        long estTok = NativeData.num(route, "estTok");
        if (estTok > 0) {
            if (tail.length() > 0) {
                tail.append(" · ");
            }
            tail.append("≈ ").append(NativeData.tokens(estTok)).append(" token");
        }
        long contentAt = NativeData.lng(route, "contentAt");
        if (contentAt > 0) {
            long ago = now - contentAt;
            if (tail.length() > 0) {
                tail.append(" · ");
            }
            tail.append(ago < 1000 ? "刚出字" : (ago / 1000) + " 秒前出字");
        }
        return tail.toString();
    }

    /** 「标签在上、等宽读数在下」的一格，挂到 row 上并返回那个读数 TextView。 */
    private TextView stat(LinearLayout row, String label, String value, int valueRole) {
        LinearLayout box = ui.column();
        TextView l = ui.text(label, Ui.SP_TINY, M3.ON_SURFACE_VARIANT, false);
        box.addView(l);
        TextView v = ui.mono(value, Ui.SP_CAPTION, valueRole);
        v.setSingleLine(true);
        v.setEllipsize(android.text.TextUtils.TruncateAt.END);
        v.setLayoutParams(ui.matchWrap(3));
        box.addView(v);
        row.addView(box, ui.weight(1));
        return v;
    }

    // ------------------------------------------------------------------
    // 取值
    // ------------------------------------------------------------------

    /** 首字耗时：优先 try 上的（更精确），退回 route 上的。 */
    private static long tryTtft(JSONObject route) {
        JSONArray tries = NativeData.arr(route, "tries");
        for (int i = tries.length() - 1; i >= 0; i--) {
            JSONObject t = tries.optJSONObject(i);
            if (t == null) {
                continue;
            }
            long v = NativeData.num(t, "ttft");
            if (v > 0) {
                return v;
            }
        }
        return NativeData.num(route, "ttft");
    }

    /**
     * 实时速度（token/秒）：已估 token ÷ 已经解码的时长。
     *
     * <p>为什么用 {@code contentAt} 当终点而不是「现在」：已经收到的内容是离散事件，
     * 用「现在」会把等待网络的时间也算进分母，速度被越拖越低，看起来像在变慢。
     * 用最后一次收到内容的时刻算的是「到目前为止的平均解码速度」，稳定且诚实。
     *
     * <p>解码起点 = 这条 try 的开始时刻 + 首字耗时。首字还没到（ttft=0）就没有速度可算。
     */
    private static long liveSpeed(JSONObject route, long now) {
        long estTok = NativeData.num(route, "estTok");
        if (estTok <= 0) {
            return 0;
        }
        long ttft = tryTtft(route);
        if (ttft <= 0) {
            return 0;
        }
        long startMs = 0;
        JSONArray tries = NativeData.arr(route, "tries");
        for (int i = tries.length() - 1; i >= 0; i--) {
            JSONObject t = tries.optJSONObject(i);
            if (t != null) {
                startMs = NativeData.parseTime(NativeData.str(t, "start", ""));
                if (startMs > 0) {
                    break;
                }
            }
        }
        if (startMs <= 0) {
            return 0;
        }
        long contentAt = NativeData.lng(route, "contentAt");
        long end = contentAt > 0 ? contentAt : now;
        long decodeMs = end - startMs - ttft;
        if (decodeMs < 300) {
            return 0;
        }
        return Math.round(estTok * 1000.0 / decodeMs);
    }

    /** 模型短名：`0-1/deepseek-v4.1-flash` → `deepseek-v4.1-flash`。 */
    private static String shortModel(String m) {
        if (m == null) {
            return "";
        }
        int slash = m.lastIndexOf('/');
        return slash >= 0 && slash + 1 < m.length() ? m.substring(slash + 1) : m;
    }

    /** 字节按 1024 进制（和网页的 KiB / MiB 一致）。 */
    private static String bytes1024(long n) {
        if (n < 1024) {
            return n + " B";
        }
        double v = n / 1024.0;
        if (v < 1024) {
            return (v < 10 ? String.format(java.util.Locale.US, "%.1f", v)
                    : String.valueOf(Math.round(v))) + " KiB";
        }
        v /= 1024.0;
        return (v < 10 ? String.format(java.util.Locale.US, "%.1f", v)
                : String.valueOf(Math.round(v))) + " MiB";
    }
}
