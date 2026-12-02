/*
 * 题练星（TiLianXing）— 完全离线的本地题库刷题应用
 * 源码说明、题库格式与构建方式见仓库根目录 README.md
 */

package com.tilianxing.quiz.data;

import java.util.ArrayList;
import java.util.List;

/** 题目模型 */
public class Question {
    public long id;
    public long bankId;
    public int qindex;
    public int type;
    public String content = "";
    public List<String> options = new ArrayList<>();
    public String answer = "";
    public String analysis = "";
    public String category = "";
    public boolean flagged;
    /** 题干配图（相对路径，如 imgs/q1_0.png；docx 表格内嵌图，看图题/配图题通用） */
    public List<String> imgPaths = new ArrayList<>();
}