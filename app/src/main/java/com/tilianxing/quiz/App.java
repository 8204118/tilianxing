/*
 * 题练星（TiLianXing）— 完全离线的本地题库刷题应用
 * 源码说明、题库格式与构建方式见仓库根目录 README.md
 */

package com.tilianxing.quiz;

import android.app.Application;

import com.tilianxing.quiz.data.Db;
import com.tilianxing.quiz.data.Prefs;

/** 应用入口：初始化本地数据库与设置 */
public class App extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        Prefs.init(this);
        Db.init(this);
    }
}