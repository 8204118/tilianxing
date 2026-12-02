/*
 * 题练星（TiLianXing）— 完全离线的本地题库刷题应用
 * 源码说明、题库格式与构建方式见仓库根目录 README.md
 */

package com.tilianxing.quiz.ui;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.tilianxing.quiz.R;
import com.tilianxing.quiz.core.QuestionType;
import com.tilianxing.quiz.data.Bank;
import com.tilianxing.quiz.data.Db;
import com.tilianxing.quiz.data.ExamRecord;
import com.tilianxing.quiz.ui.dialog.ConfirmDialog;
import com.tilianxing.quiz.ui.widget.BarChartView;
import com.tilianxing.quiz.util.Ui;

import java.util.List;
import java.util.Locale;

/** 练习统计：全局指标 / 7日柱状 / 题型 / 题库 / 考试记录 */
public class StatsActivity extends BaseActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_stats);
        findViewById(R.id.btnBack).setOnClickListener(v -> finish());

        findViewById(R.id.btnClearExam).setOnClickListener(v ->
                ConfirmDialog.show(this, "清空考试记录", "将删除全部模拟考试成绩，练习记录与题库不受影响。确定？",
                        () -> {
                            Db.clearExams();
                            refresh();
                            Ui.toast(this, "已清空考试记录");
                        }));
        findViewById(R.id.btnClear).setOnClickListener(v ->
                ConfirmDialog.show(this, "清空练习记录", "将清空全部答题记录与顺序进度，错题本、收藏与题库不受影响。确定？",
                        () -> {
                            Db.clearRecords();
                            refresh();
                            Ui.toast(this, "已清空练习记录");
                        }));
        findViewById(R.id.btnClearWrong).setOnClickListener(v ->
                ConfirmDialog.show(this, "清空错题本", "将清空全部错题记录，确定？",
                        () -> {
                            Db.clearWrongs();
                            refresh();
                            Ui.toast(this, "已清空错题本");
                        }));
        findViewById(R.id.btnClearFav).setOnClickListener(v ->
                ConfirmDialog.show(this, "清空收藏", "将清空全部收藏题目，确定？",
                        () -> {
                            Db.clearFavs();
                            refresh();
                            Ui.toast(this, "已清空收藏");
                        }));
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        // 题型正确率
        LinearLayout typeBox = findViewById(R.id.typeBox);
        typeBox.removeAllViews();
        int[][] ts = Db.typeStats();
        for (int t = 0; t < QuestionType.COUNT; t++) {
            if (ts[t][1] <= 0) continue;
            typeBox.addView(statRow(QuestionType.NAMES[t],
                    ts[t][1], ts[t][0], ts[t][1] <= 0 ? 0 : Math.round(ts[t][0] * 100f / ts[t][1])));
        }
        if (typeBox.getChildCount() == 0) {
            typeBox.addView(Ui.text(this, "暂无练习记录", 13, R.attr.tlTextSub, 0));
        }

        // 题库进度
        LinearLayout bankBox = findViewById(R.id.bankBox);
        bankBox.removeAllViews();
        List<Bank> banks = Db.listBanks();
        if (banks.isEmpty()) {
            bankBox.addView(Ui.text(this, "暂无题库", 13, R.attr.tlTextSub, 0));
        }
        for (Bank b : banks) {
            int done = Math.min(b.questionCount, b.doneCount);
            int pct = b.questionCount <= 0 ? 0 : Math.round(done * 100f / b.questionCount);
            bankBox.addView(statRow(b.name, b.questionCount, done, pct));
        }

        // 考试记录
        LinearLayout examBox = findViewById(R.id.examBox);
        examBox.removeAllViews();
        List<ExamRecord> exams = Db.listExams(10);
        if (exams.isEmpty()) {
            examBox.addView(Ui.text(this, "暂无考试记录", 13, R.attr.tlTextSub, 0));
        }
        for (ExamRecord e : exams) {
            TextView row = Ui.text(this, Ui.fmtTime(e.finishedAt) + "  " + e.name + "（" + e.bankName + "）  "
                            + Math.round(e.score) + " / " + Math.round(e.full) + " 分",
                    14, R.attr.tlText, 0);
            row.setPadding(0, Ui.dp(this, 5), 0, 0);
            long id = e.id;
            row.setOnClickListener(v -> ExamResultActivity.start(this, id));
            examBox.addView(row);
        }
    }

    private View statRow(String label, int total, int done, int pct) {
        View v = LayoutInflater.from(this).inflate(R.layout.item_stat_row, null);
        ((TextView) v.findViewById(R.id.label)).setText(label);
        ProgressBar pb = v.findViewById(R.id.progress);
        pb.setProgress(Math.max(0, Math.min(100, pct)));
        ((TextView) v.findViewById(R.id.value)).setText(done + " / " + total + "（" + pct + "%）");
        return v;
    }
}