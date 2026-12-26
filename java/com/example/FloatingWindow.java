package com.example;

import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

public class FloatingWindow {

    // ---- ImGui 暗色主题配色 ----
    private static final int COL_BG        = 0xFF0F0F0F; // WindowBg
    private static final int COL_TITLE_BG  = 0xFF4296FA; // TitleBgActive (ImGui 蓝)
    private static final int COL_BORDER    = 0xFF3C3C3C; // Border
    private static final int COL_TEXT      = 0xFFF0F0F0; // Text
    private static final int COL_TEXT_DIM  = 0xFF9A9A9A; // TextDisabled
    private static final int COL_SEP       = 0xFF2A2A2A; // Separator
    private static final int COL_ACCENT    = 0xFF4296FA; // 强调色
    private static final int COL_BTN_HOV   = 0xFFD83B3B; // 关闭按钮 hover/pressed
    private static final int COL_BTN_PRS   = 0xFFA82C2C;

    private static int dp(Context ctx, float v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v,
                ctx.getResources().getDisplayMetrics()));
    }

    public static void main(String[] args) throws Exception {
        Looper.prepareMainLooper();

        Class<?> atCls = Class.forName("android.app.ActivityThread");
        Object at = atCls.getMethod("currentActivityThread").invoke(null);
        final Context ctx = (Context) atCls.getMethod("getSystemContext").invoke(at);
        final WindowManager wm =
                (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);

        // ============ 根容器（ImGui Window） ============
        final LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);

        GradientDrawable rootBg = new GradientDrawable();
        rootBg.setColor(COL_BG);
        rootBg.setCornerRadius(dp(ctx, 4));
        rootBg.setStroke(Math.max(1, dp(ctx, 1)), COL_BORDER);
        root.setBackground(rootBg);
        root.setClipToOutline(true); // 让子 View 也跟随圆角

        // ============ 标题栏 ============
        LinearLayout titleBar = new LinearLayout(ctx);
        titleBar.setOrientation(LinearLayout.HORIZONTAL);
        titleBar.setGravity(Gravity.CENTER_VERTICAL);
        titleBar.setPadding(dp(ctx, 10), 0, dp(ctx, 4), 0);

        GradientDrawable titleBg = new GradientDrawable();
        titleBg.setColor(COL_TITLE_BG);
        titleBg.setCornerRadii(new float[]{
                dp(ctx, 4), dp(ctx, 4), // 左上
                dp(ctx, 4), dp(ctx, 4), // 右上
                0, 0, 0, 0              // 底部直角
        });
        titleBar.setBackground(titleBg);

        // 标题文字
        TextView title = new TextView(ctx);
        title.setText("Neko安全清理");
        title.setTextColor(COL_TEXT);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        title.setSingleLine(true);
        titleBar.addView(title, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        // 关闭按钮 ✕
        TextView close = new TextView(ctx);
        close.setText("✕");
        close.setTextColor(COL_TEXT);
        close.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        close.setGravity(Gravity.CENTER);
        close.setClickable(true);

        int btnSize = dp(ctx, 22);
        LinearLayout.LayoutParams closeLp =
                new LinearLayout.LayoutParams(btnSize, btnSize);
        closeLp.leftMargin = dp(ctx, 6);
        titleBar.addView(close, closeLp);

        // 关闭按钮状态（透明 → 红 → 深红）
        GradientDrawable btnNorm = new GradientDrawable();
        btnNorm.setColor(0x00000000);
        btnNorm.setCornerRadius(dp(ctx, 2));

        GradientDrawable btnHov = new GradientDrawable();
        btnHov.setColor(COL_BTN_HOV);
        btnHov.setCornerRadius(dp(ctx, 2));

        GradientDrawable btnPrs = new GradientDrawable();
        btnPrs.setColor(COL_BTN_PRS);
        btnPrs.setCornerRadius(dp(ctx, 2));

        StateListDrawable btnStates = new StateListDrawable();
        btnStates.addState(new int[]{android.R.attr.state_pressed}, btnPrs);
        btnStates.addState(new int[]{android.R.attr.state_focused}, btnHov);
        btnStates.addState(new int[]{android.R.attr.state_hovered}, btnHov);
        btnStates.addState(new int[]{}, btnNorm);
        close.setBackground(btnStates);

        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try { wm.removeView(root); } catch (Throwable ignored) {}
                System.exit(0);
            }
        });

        root.addView(titleBar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(ctx, 30)));

        // ============ 内容区 ============
        LinearLayout content = new LinearLayout(ctx);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 12));

        // 状态行（强调色圆点 + 文本）
        TextView status = new TextView(ctx);
        status.setText("● 运行中");
        status.setTextColor(COL_ACCENT);
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        content.addView(status);

        // Separator
        View sep = new View(ctx);
        sep.setBackgroundColor(COL_SEP);
        LinearLayout.LayoutParams sepLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                Math.max(1, dp(ctx, 1)));
        sepLp.topMargin = dp(ctx, 8);
        sepLp.bottomMargin = dp(ctx, 8);
        content.addView(sep, sepLp);

        // 信息行
        TextView line1 = new TextView(ctx);
        line1.setText("扫描路径: /sdcard");
        line1.setTextColor(COL_TEXT_DIM);
        line1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        content.addView(line1);

        TextView line2 = new TextView(ctx);
        line2.setText("已清理: 0 项");
        line2.setTextColor(COL_TEXT_DIM);
        line2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        LinearLayout.LayoutParams l2lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        l2lp.topMargin = dp(ctx, 4);
        content.addView(line2, l2lp);

        root.addView(content, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        // ============ 加入 WindowManager ============
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                dp(ctx, 190),
                WindowManager.LayoutParams.WRAP_CONTENT,
                2006, // TYPE_SYSTEM_OVERLAY
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = 100;
        lp.y = 150;
        lp.title = "Neko安全清理";

        wm.addView(root, lp);

        Looper.loop();
    }
}
