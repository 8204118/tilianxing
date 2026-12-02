/*
 * 题练星（TiLianXing）— 完全离线的本地题库刷题应用
 * 源码说明、题库格式与构建方式见仓库根目录 README.md
 */

package com.tilianxing.quiz.ui.dialog;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.Window;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.tilianxing.quiz.R;
import com.tilianxing.quiz.util.Ui;

/**
 * 答题卡：宫格总览 + 跳题。
 * 窗口按屏幕限定高度、宫格置于滚动容器内——题目再多也能滑到底；
 * 列数按屏宽自适应；点题号跳转后自动关闭。
 */
public final class AnswerSheetDialog {

    public interface OnJump {
        void onJump(int position);
    }

    /** 状态：0 未答 1 答对 2 答错 */
    public static void show(Context c, int total, int current, int[] states, String title, OnJump jump) {
        DisplayMetrics dm = c.getResources().getDisplayMetrics();
        int screenDp = Math.round(dm.widthPixels / Math.max(1f, dm.density));
        // 列数按屏宽自适应（每格约 52dp，5~8 列）
        int cols = Math.max(5, Math.min(8, (screenDp - 40) / 52));
        int cell = 46;

        final Dialog dialog = new Dialog(c);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Ui.bg(Ui.attrColor(c, R.attr.tlBg), Ui.dp(c, 16)));
        int pad = Ui.dp(c, 14);
        root.setPadding(pad, Ui.dp(c, 12), pad, pad);

        // 标题 + 统计
        TextView head = new TextView(c);
        head.setText(title);
        head.setTextSize(16);
        head.setTextColor(Ui.attrColor(c, R.attr.tlText));
        head.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(head);

        // 图例
        LinearLayout legend = new LinearLayout(c);
        legend.setOrientation(LinearLayout.HORIZONTAL);
        legend.setGravity(Gravity.CENTER);
        legend.setPadding(0, Ui.dp(c, 10), 0, Ui.dp(c, 8));
        int chipBg = Ui.attrColor(c, R.attr.tlChipBg);
        int primary = Ui.attrColor(c, R.attr.tlPrimary);
        int green = Ui.attrColor(c, R.attr.tlGreen);
        int red = Ui.attrColor(c, R.attr.tlRed);
        int textColor = Ui.attrColor(c, R.attr.tlText);
        int onPrimary = Ui.attrColor(c, R.attr.tlOnPrimary);
        legend.addView(legendChip(c, "未答", chipBg, textColor));
        legend.addView(legendChip(c, "答对", green, onPrimary));
        legend.addView(legendChip(c, "答错", red, onPrimary));
        legend.addView(legendChip(c, "当前", primary, onPrimary));
        root.addView(legend);

        // 宫格（自适应列数）
        GridLayout grid = new GridLayout(c);
        grid.setColumnCount(cols);
        for (int i = 0; i < total; i++) {
            TextView t = new TextView(c);
            t.setText(String.valueOf(i + 1));
            t.setTextSize(13);
            t.setGravity(Gravity.CENTER);
            t.setTextColor(textColor);
            int bg = chipBg;
            if (i == current) {
                t.setTextColor(onPrimary);
                bg = primary;
            } else if (states[i] == 1) {
                t.setTextColor(onPrimary);
                bg = green;
            } else if (states[i] == 2) {
                t.setTextColor(onPrimary);
                bg = red;
            }
            t.setBackground(Ui.bg(bg, Ui.dp(c, 10)));
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.width = Ui.dp(c, cell);
            lp.height = Ui.dp(c, cell);
            lp.setMargins(Ui.dp(c, 3), Ui.dp(c, 3), Ui.dp(c, 3), Ui.dp(c, 3));
            final int pos = i;
            t.setOnClickListener(v -> {
                if (jump != null) jump.onJump(pos);
                dialog.dismiss();
            });
            grid.addView(t, lp);
        }

        // 滚动容器占满剩余高度：题目再多也能滑到底
        ScrollView sv = new ScrollView(c);
        sv.setFillViewport(true);
        sv.addView(grid, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        root.addView(sv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        // 关闭按钮
        TextView close = new TextView(c);
        close.setText("关闭");
        close.setTextSize(15);
        close.setTypeface(Typeface.DEFAULT_BOLD);
        close.setGravity(Gravity.CENTER);
        close.setTextColor(Ui.attrColor(c, R.attr.tlPrimary));
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 46));
        closeLp.topMargin = Ui.dp(c, 8);
        close.setLayoutParams(closeLp);
        close.setBackground(Ui.bg(Ui.attrColor(c, R.attr.tlSurface), Ui.dp(c, 12)));
        close.setOnClickListener(v -> dialog.dismiss());
        root.addView(close);

        dialog.setContentView(root);
        dialog.show();
        Window win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(0x00000000));
            win.setLayout(Math.round(dm.widthPixels * 0.92f), Math.round(dm.heightPixels * 0.78f));
        }
    }

    private static TextView legendChip(Context c, String label, int color, int textColor) {
        TextView t = new TextView(c);
        t.setText(label);
        t.setTextSize(11);
        t.setTextColor(textColor);
        t.setBackground(Ui.bg(color, Ui.dp(c, 10)));
        t.setPadding(Ui.dp(c, 8), Ui.dp(c, 3), Ui.dp(c, 8), Ui.dp(c, 3));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(Ui.dp(c, 4), 0, Ui.dp(c, 4), 0);
        t.setLayoutParams(lp);
        return t;
    }
}