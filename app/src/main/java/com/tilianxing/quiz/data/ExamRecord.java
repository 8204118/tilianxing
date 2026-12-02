/*
 * 题练星（TiLianXing）— 完全离线的本地题库刷题应用
 * 源码说明、题库格式与构建方式见仓库根目录 README.md
 */

package com.tilianxing.quiz.data;

import com.tilianxing.quiz.core.QuestionType;

import java.util.ArrayList;
import java.util.List;

/** 考试记录模型 */
public class ExamRecord {
    public long id;
    public long bankId;
    public String bankName = "";
    public String name = "";
    public int total;
    public int done;
    public int correct;
    public double score;
    public double full;
    public int durationSec;
    public long finishedAt;
    public List<Long> wrongIds = new ArrayList<>();
    /** 整份答题卡快照（考试复盘用），旧记录可能为空 */
    public List<ExamItem> items = new ArrayList<>();
    /** [题型][0=答对, 1=总数] */
    public int[][] typeDetail = new int[QuestionType.COUNT][2];
}