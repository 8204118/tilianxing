/*
 * 题练星（TiLianXing）— 完全离线的本地题库刷题应用
 * 源码说明、题库格式与构建方式见仓库根目录 README.md
 */

package com.tilianxing.quiz.ui;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.tilianxing.quiz.R;
import com.tilianxing.quiz.core.QuestionType;
import com.tilianxing.quiz.data.Db;
import com.tilianxing.quiz.data.ExamRecord;
import com.tilianxing.quiz.data.Question;
import com.tilianxing.quiz.util.ShareUtil;
import com.tilianxing.quiz.util.Ui;

import java.util.List;
import java.util.Locale;

/** 考试成绩单 */
public class ExamResultActivity extends BaseActivity {

    private static final String EXTRA_EXAM = "exam_id";
    private ExamRecord record;

    public static void start(Context c, long examId) {
        Intent it = new Intent(c, ExamResultActivity.class);
        it.putExtra(EXTRA_EXAM, examId);
        c.startActivity(it);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_exam_result);

        long examId = getIntent().getLongExtra(EXTRA_EXAM, 0);
        record = Db.getExam(examId);

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());

        TextView scoreTv = findViewById(R.id.scoreTv);
        TextView verdict = findViewById(R.id.verdict);
        TextView statDuration = findViewById(R.id.statDuration);
        TextView statCorrect = findViewById(R.id.statCorrect);
        TextView statRate = findViewById(R.id.statRate);

        int scoreInt = (int) Math.round(record.score);
        int fullInt = (int) Math.round(record.full);
        scoreTv.setText(scoreInt + " / " + fullInt + " 分");
        int rate = record.total <= 0 ? 0 : Math.round(record.correct * 100f / record.total);
        verdict.setText(rate >= 90 ? "优秀" : rate >= 75 ? "良好" : rate >= 60 ? "及格" : "继续加油");
        statDuration.setText(Ui.fmtClock(record.durationSec));
        statCorrect.setText(record.correct + " / " + record.total);
        statRate.setText(rate + "%");

        // 各题型
        LinearLayout typeBox = findViewById(R.id.typeBox);
        typeBox.removeAllViews();
        for (int t = 0; t < QuestionType.COUNT; t++) {
            if (record.typeDetail[t][1] <= 0) continue;
            int ok = record.typeDetail[t][0];
            int total = record.typeDetail[t][1];
            TextView row = Ui.text(this,
                    QuestionType.NAMES[t] + "：" + ok + " / " + total
                            + "（" + (total <= 0 ? 0 : Math.round(ok * 100f / total)) + "%）",
                    14, ok == total ? R.attr.tlGreen : (ok == 0 ? R.attr.tlRed : R.attr.tlTextSub), 0);
            row.setPadding(0, Ui.dp(this, 4), 0, 0);
            typeBox.addView(row);
        }

        // 错题回顾已移除：题目明细统一由「考试复盘」页展示
        findViewById(R.id.btnReview).setOnClickListener(v -> {
            if (record.items.isEmpty()) {
                Ui.toast(this, "这场旧考试没有答题卡记录，只有成绩");
                return;
            }
            ReviewActivity.start(this, record.id);
        });
        findViewById(R.id.btnRetry).setOnClickListener(v -> {
            if (record.wrongIds.isEmpty()) {
                Ui.toast(this, "没有错题");
                return;
            }
            PracticeActivity.startPractice(this, record.bankId, record.wrongIds, 0,
                    PracticeActivity.MODE_WRONG, "错题重练", false);
        });
        findViewById(R.id.btnAgain).setOnClickListener(v -> {
            startActivity(new Intent(this, ExamConfigActivity.class)
                    .putExtra(ExamConfigActivity.EXTRA_BANK, record.bankId));
            finish();
        });
    }
}