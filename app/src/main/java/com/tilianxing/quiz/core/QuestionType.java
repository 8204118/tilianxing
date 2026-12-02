/*
 * 题练星（TiLianXing）— 完全离线的本地题库刷题应用
 * 源码说明、题库格式与构建方式见仓库根目录 README.md
 */

package com.tilianxing.quiz.core;

/** 题型常量 */
public final class QuestionType {
    public static final int SINGLE = 0;
    public static final int MULTI = 1;
    public static final int JUDGE = 2;
    public static final int FILL = 3;
    public static final int SHORT = 4;
    public static final int SORT = 5;
    public static final int LOOK = 6;

    /** 题型总数（数组遍历用） */
    public static final int COUNT = 7;

    public static final String[] NAMES = {"单选题", "多选题", "判断题", "填空题", "简答题", "排序题", "看图题"};
    public static final String[] SHORT_NAMES = {"单选", "多选", "判断", "填空", "简答", "排序", "看图"};

    private QuestionType() {}

    public static boolean valid(int t) {
        return t >= 0 && t < COUNT;
    }

    /** 是否参与模拟考试自动判分（简答/看图不参与） */
    public static boolean examinable(int t) {
        return t != SHORT && t != LOOK;
    }

    /** 根据文本识别题型，失败返回 -1 */
    public static int fromText(String s) {
        if (s == null) return -1;
        String h = AnswerUtil.toHalfWidth(s).trim();
        if (h.contains("多选")) return MULTI;
        if (h.contains("判断")) return JUDGE;
        if (h.contains("填空")) return FILL;
        if (h.contains("简答") || h.contains("问答")) return SHORT;
        if (h.contains("排序") || h.contains("排顺序") || h.contains("顺序题")) return SORT;
        if (h.contains("看图") || h.contains("识图") || h.contains("图片题")) return LOOK;
        if (h.contains("单选") || h.contains("选择")) return SINGLE;
        return -1;
    }
}