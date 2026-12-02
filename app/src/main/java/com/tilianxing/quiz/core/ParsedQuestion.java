/*
 * 题练星（TiLianXing）— 完全离线的本地题库刷题应用
 * 源码说明、题库格式与构建方式见仓库根目录 README.md
 */

package com.tilianxing.quiz.core;

import java.util.ArrayList;
import java.util.List;

/** 解析中的一道题目（导入阶段的数据载体） */
public class ParsedQuestion {
    public int type = QuestionType.SINGLE;
    public String content = "";
    public List<String> options = new ArrayList<>();
    public String answer = "";
    public String analysis = "";
    public String category = "";
    /** 来源行号（1 起，用于错误提示） */
    public int sourceRow = 0;
    /** 行内图片字节（docx 表格内嵌图，导入时落盘） */
    public List<byte[]> images = new ArrayList<>();

    public ParsedQuestion copy() {
        ParsedQuestion q = new ParsedQuestion();
        q.type = type;
        q.content = content;
        q.options = new ArrayList<>(options);
        q.answer = answer;
        q.analysis = analysis;
        q.category = category;
        q.sourceRow = sourceRow;
        q.images = new ArrayList<>(images);
        return q;
    }
}
