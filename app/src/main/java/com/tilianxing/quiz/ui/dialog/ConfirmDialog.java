/*
 * 题练星（TiLianXing）— 完全离线的本地题库刷题应用
 * 源码说明、题库格式与构建方式见仓库根目录 README.md
 */

package com.tilianxing.quiz.ui.dialog;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;

/** 通用确认对话框 */
public final class ConfirmDialog {

    public interface Callback {
        void onOk();
    }

    private ConfirmDialog() {}

    public static void show(Context c, String title, String message, Callback ok) {
        show(c, title, message, "确定", ok);
    }

    public static void show(Context c, String title, String message, String okText, Callback ok) {
        new AlertDialog.Builder(c)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton(okText, (d, w) -> {
                    if (ok != null) ok.onOk();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 危险操作（红色确认键） */
    public static void showDanger(Context c, String title, String message, Callback ok) {
        new AlertDialog.Builder(c)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton("删除", (d, w) -> {
                    if (ok != null) ok.onOk();
                })
                .setNegativeButton("取消", null)
                .show();
    }
}