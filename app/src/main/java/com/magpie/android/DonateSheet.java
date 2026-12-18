package com.magpie.android;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 赞赏作者面板。
 *
 * <p>抽成独立类是因为它要在两个地方用：原生首页（{@link NativeHome}）和
 * 网页壳（{@link MainActivity}）。以前它写死在 NativeHome 里，网页里点菜单
 * 只能被转回原生界面才看得到。
 */
final class DonateSheet {

    private static final String ALIPAY_URL = "https://qr.alipay.com/fkx14569btoofplf4ketx74";

    private DonateSheet() {
    }

    static void show(final Activity act, final ShellUpdateFlow.Style style) {
        final Ui ui = new Ui(act);

        LinearLayout box = ui.column();
        int pad = ui.dp(18);
        box.setPadding(pad, ui.dp(6), pad, ui.dp(10));

        TextView tip = ui.text("如果这个移植对你有用，可以请我喝杯咖啡。\n"
                        + "赞赏纯属自愿，不构成任何服务承诺；magpie 本体由 yetone 开发，"
                        + "本项目只是非官方 Android 移植。",
                Ui.SP_BODY, M3.ON_SURFACE_VARIANT, false);
        tip.setLineSpacing(ui.dp(2), 1f);
        tip.setLayoutParams(ui.matchWrap(8));
        box.addView(tip);

        // 支付宝一键跳转：收款码的内容本身就是一个 https 链接，
        // 点按钮直接拉起支付宝到付款页，不用扫码
        TextView alipayBtn = ui.pill("用支付宝赞赏（不用扫码）",
                M3.PRIMARY_CONTAINER, M3.ON_PRIMARY_CONTAINER);
        alipayBtn.setPadding(ui.dp(18), ui.dp(11), ui.dp(18), ui.dp(11));
        alipayBtn.setLayoutParams(ui.matchWrap(10));
        alipayBtn.setOnClickListener(v -> openAlipay(act));
        box.addView(alipayBtn);

        box.addView(ui.text("微信", Ui.SP_BODY_LG, M3.ON_SURFACE, true));
        ImageView wx = new ImageView(act);
        wx.setImageResource(R.drawable.donate_wechat);
        wx.setScaleType(ImageView.ScaleType.FIT_CENTER);
        wx.setAdjustViewBounds(true);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(260));
        wlp.topMargin = ui.dp(6);
        wlp.bottomMargin = ui.dp(14);
        box.addView(wx, wlp);
        wx.setOnClickListener(v -> zoom(act, style, R.drawable.donate_wechat, "微信赞赏码"));

        box.addView(ui.text("支付宝", Ui.SP_BODY_LG, M3.ON_SURFACE, true));
        ImageView ali = new ImageView(act);
        ali.setImageResource(R.drawable.donate_alipay);
        ali.setScaleType(ImageView.ScaleType.FIT_CENTER);
        ali.setAdjustViewBounds(true);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(260));
        alp.topMargin = ui.dp(6);
        box.addView(ali, alp);
        ali.setOnClickListener(v -> zoom(act, style, R.drawable.donate_alipay, "支付宝收款码"));

        TextView hint = ui.text("点图片可放大，长按保存或直接扫码", Ui.SP_CAPTION,
                M3.ON_SURFACE_VARIANT, false);
        hint.setLayoutParams(ui.matchWrap(8));
        box.addView(hint);

        ScrollView scroll = new ScrollView(act);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(box);

        android.app.AlertDialog dlg = new android.app.AlertDialog.Builder(act)
                .setTitle("赞赏作者")
                .setView(scroll)
                .setPositiveButton("关闭", null)
                .create();
        if (style != null) {
            style.apply(dlg);
        }
        dlg.show();
    }

    /** 一键跳支付宝；没装就退回复制链接。 */
    private static void openAlipay(Activity act) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(ALIPAY_URL));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(i);
        } catch (Exception e) {
            ClipboardManager cm = (ClipboardManager) act.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("magpie", ALIPAY_URL));
            }
            Toast.makeText(act, "打不开支付宝，链接已复制：" + ALIPAY_URL, Toast.LENGTH_LONG).show();
        }
    }

    /** 点图片放大，方便扫码或长按保存。 */
    private static void zoom(Activity act, ShellUpdateFlow.Style style, int resId, String title) {
        Ui ui = new Ui(act);
        ImageView iv = new ImageView(act);
        iv.setImageResource(resId);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setAdjustViewBounds(true);
        iv.setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(8));
        android.app.AlertDialog dlg = new android.app.AlertDialog.Builder(act)
                .setTitle(title)
                .setView(iv)
                .setPositiveButton("关闭", null)
                .create();
        if (style != null) {
            style.apply(dlg);
        }
        dlg.show();
    }
}
