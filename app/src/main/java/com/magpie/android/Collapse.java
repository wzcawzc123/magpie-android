package com.magpie.android;

import android.os.Handler;
import android.os.Looper;

import java.util.HashMap;
import java.util.Map;

import android.content.Context;
import android.view.View;
import android.widget.TextView;

import java.util.HashSet;
import java.util.Set;

/**
 * 折叠状态的小仓库。
 *
 * <p>列表页每次刷新都会把 View 整个重建一遍（没有 RecyclerView 可复用），
 * 所以「这块是展开还是收起」不能只看 View，得落在 pref 里：刷完重建时
 * 用 {@link #expanded} 问一句，就还是用户上次看到的样子。
 *
 * <p>存法很土但够用：{@code "1#key"} 表示展开，{@code "0#key"} 表示收起。
 * pref 里没这个 key 就用调用方给的默认值。
 */
final class Collapse {

    private static final String PREF = "collapse_state";

    private Collapse() {
    }

    /**
     * 内存快照：{@code key -> 是否展开}。
     *
     * <p>为什么需要：账号页每个 provider / account 渲染时都会问一次
     * {@link #expanded}，原来每次都把整个 StringSet 取出来线性扫一遍，
     * 账号一多就是 O(n²)；写入同样是复制全集。这里改成启动时载入一次
     * 快照，读 O(1)，写只更新内存 + 延迟落盘。
     */
    private static Map<String, Boolean> cache;

    /** 延迟落盘：连点多个折叠头时只写一次盘。 */
    private static final Handler WRITER = new Handler(Looper.getMainLooper());
    private static Context appCtx;
    private static final Runnable FLUSH = Collapse::flush;

    private static synchronized Map<String, Boolean> snapshot(Context ctx) {
        if (cache != null) {
            return cache;
        }
        appCtx = ctx.getApplicationContext();
        Map<String, Boolean> m = new HashMap<>();
        Set<String> raw = appCtx.getSharedPreferences("magpie_prefs", Context.MODE_PRIVATE)
                .getStringSet(PREF, new HashSet<String>());
        if (raw != null) {
            for (String s : raw) {
                if (s == null || s.length() <= 2 || s.charAt(1) != '#') {
                    continue;
                }
                m.put(s.substring(2), s.charAt(0) == '1');
            }
        }
        cache = m;
        return cache;
    }

    /** 这个 key 现在是展开的吗？没记录过就返回 {@code byDefault}。 */
    static boolean expanded(Context ctx, String key, boolean byDefault) {
        Boolean v = snapshot(ctx).get(key);
        return v == null ? byDefault : v;
    }

    static void setExpanded(Context ctx, String key, boolean on) {
        snapshot(ctx).put(key, on);
        WRITER.removeCallbacks(FLUSH);
        WRITER.postDelayed(FLUSH, 250);
    }

    private static synchronized void flush() {
        if (cache == null || appCtx == null) {
            return;
        }
        Set<String> next = new HashSet<>();
        for (Map.Entry<String, Boolean> e : cache.entrySet()) {
            next.add((e.getValue() ? "1#" : "0#") + e.getKey());
        }
        appCtx.getSharedPreferences("magpie_prefs", Context.MODE_PRIVATE)
                .edit().putStringSet(PREF, next).apply();
    }

    /**
     * 清掉不在当前账号集合里的旧键。
     *
     * <p>状态集只增不减的话会随历史账号无限增长（改名、删账号都会留下孤儿键），
     * 渲染成本和存储都跟着涨。账号页渲染时把「当前存在的键」传进来即可。
     */
    static void retainOnly(Context ctx, Set<String> aliveKeys) {
        if (aliveKeys == null) {
            return;
        }
        boolean changed = snapshot(ctx).keySet().retainAll(aliveKeys);
        if (changed) {
            WRITER.removeCallbacks(FLUSH);
            WRITER.postDelayed(FLUSH, 250);
        }
    }

    /**
     * 只清理某一前缀下、不在 {@code aliveKeys} 里的键。
     *
     * <p>为什么按前缀：折叠状态是全局共用的（账号页的 prov:/acct:、
     * 脱敏页上下文内联的其它前缀）。整表 retainAll 会顺手删掉别的页面
     * 正在用的键。号页只管自己的前缀就够了。
     */
    static void retainPrefix(Context ctx, String prefix, Set<String> aliveKeys) {
        if (aliveKeys == null) {
            return;
        }
        Map<String, Boolean> m = snapshot(ctx);
        boolean changed = false;
        java.util.Iterator<String> it = m.keySet().iterator();
        while (it.hasNext()) {
            String k = it.next();
            if (k.startsWith(prefix) && !aliveKeys.contains(k)) {
                it.remove();
                changed = true;
            }
        }
        if (changed) {
            WRITER.removeCallbacks(FLUSH);
            WRITER.postDelayed(FLUSH, 250);
        }
    }

    /**
     * 一个可折叠单元：箭头 + 内容块，外加一块「展开时藏起来」的摘要行。
     *
     * <p>账号卡用它：收起时那一行 teaser 显示余额/最紧额度，展开后正文里
     * 已经有同样的数字，再把 teaser 摆着就是重复。
     */
    static final class Unit {

        final TextView arrow;
        final View body;
        final View teaser;
        boolean expanded;

        Unit(TextView arrow, View body, View teaser, boolean expanded) {
            this.arrow = arrow;
            this.body = body;
            this.teaser = teaser;
            this.expanded = expanded;
            apply();
        }

        void set(boolean on) {
            expanded = on;
            apply();
        }

        void toggle() {
            set(!expanded);
        }

        /**
         * 首次展开时要跑的一次性动作（懒构建详情）。
         *
         * <p>为什么需要：账号页每个账号原来无论展开与否都执行 buildDetail，
         * 折叠着看不见的详情也占 View、Drawable、监听器和测量成本；
         * 账号越多，首绘和每轮 40 秒自动刷新越容易掉帧。
         */
        Runnable onFirstExpand;
        private boolean firstExpandDone;

        void setOnFirstExpand(Runnable r) {
            this.onFirstExpand = r;
        }

        private void apply() {
            if (arrow != null) {
                arrow.setText(expanded ? "\u25BE" : "\u25B8");
            }
            if (expanded && !firstExpandDone && onFirstExpand != null) {
                firstExpandDone = true;
                onFirstExpand.run();
            }
            if (body != null) {
                body.setVisibility(expanded ? View.VISIBLE : View.GONE);
            }
            if (teaser != null) {
                teaser.setVisibility(expanded ? View.GONE : View.VISIBLE);
            }
            // 无障碍：TalkBack 需要知道「现在展开了没有」。
            // 箭头只是个文本符号 ▸/▾，读屏念不出状态。
            if (body != null) {
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    body.setStateDescription(expanded ? "已展开" : "已收起");
                }
            }
        }
    }

    /**
     * 给一行标题装上折叠能力，点了就地展开/收起（不重画页面，滚动位置不跳）。
     */
    static void wire(final Context ctx, View header, final Unit unit, final String key) {
        header.setClickable(true);
        header.setFocusable(true);
        header.setOnClickListener(v -> {
            unit.toggle();
            setExpanded(ctx, key, unit.expanded);
        });
    }
}
