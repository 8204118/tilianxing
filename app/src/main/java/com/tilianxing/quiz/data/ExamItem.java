/*
 * 题练星（TiLianXing）— 完全离线的本地题库刷题应用
 * 源码说明、题库格式与构建方式见仓库根目录 README.md
 */

package com.tilianxing.quiz.data;

import java.util.ArrayList;
import java.util.List;

/**
 * 考试复盘用的单题快照。
 *
 * <p>考试时如果开了「随机打乱选项顺序」，题目原始选项顺序和考生看到的顺序并不一致，
 * 事后再去读题库会把「你的答案 B」对到一个完全不同的选项上。所以交卷时把当时的
 * 题干、选项顺序、正确答案、考生作答一起存下来，复盘只读这份快照，题目被改被删也不影响。
 */
public class ExamItem {

    public long qid;
    public int type;
    public String content = "";
    public List<String> options = new ArrayList<>();
    /** 按「当时显示的选项顺序」重映射后的正确答案，如 "AC" / "正确" 原文 */
    public String correct = "";
    public String userAnswer = "";
    public String analysis = "";

    /** 是否作答过 */
    public boolean answered() {
        return userAnswer != null && !userAnswer.trim().isEmpty();
    }
}
