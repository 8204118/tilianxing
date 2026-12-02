/*
 * 题练星（TiLianXing）— 完全离线的本地题库刷题应用
 * 源码说明、题库格式与构建方式见仓库根目录 README.md
 */

package com.tilianxing.quiz.ui.dialog;

import android.app.AlertDialog;
import android.content.Context;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;

import com.tilianxing.quiz.util.Ui;

/** 单行输入对话框 */
public final class InputDialog {

    public interface Callback {
        void onOk(String text);
    }

    private InputDialog() {}

    public static void show(Context c, String title, String initial, String hint, Callback ok) {
        EditText et = new EditText(c);
        et.setInputType(InputType.TYPE_CLASS_TEXT);
        et.setText(initial == null ? "" : initial);
        et.setHint(hint == null ? "" : hint);
        et.setSelectAllOnFocus(true);
        et.setPadding(Ui.dp(c, 12), Ui.dp(c, 8), Ui.dp(c, 12), Ui.dp(c, 8));
        LinearLayout wrap = new LinearLayout(c);
        wrap.setPadding(Ui.dp(c, 24), Ui.dp(c, 12), Ui.dp(c, 24), 0);
        wrap.addView(et);
        new AlertDialog.Builder(c)
                .setTitle(title)
                .setView(wrap)
                .setPositiveButton("确定", (d, w) -> {
                    if (ok != null) ok.onOk(et.getText().toString().trim());
                })
                .setNegativeButton("取消", null)
                .show();
    }
}