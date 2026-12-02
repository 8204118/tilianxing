/*
 * 题练星（TiLianXing）— 完全离线的本地题库刷题应用
 * 源码说明、题库格式与构建方式见仓库根目录 README.md
 */

package com.tilianxing.quiz.ui;

import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.tilianxing.quiz.R;
import com.tilianxing.quiz.core.AnswerUtil;
import com.tilianxing.quiz.core.QuestionType;
import com.tilianxing.quiz.data.Db;
import com.tilianxing.quiz.data.ExamItem;
import com.tilianxing.quiz.data.ExamRecord;
import com.tilianxing.quiz.util.TextUtil;
import com.tilianxing.quiz.util.Ui;

import java.util.ArrayList;
import java.util.List;

/**
 * 考试复盘：把交卷时存下的整份答题卡逐题回看。
 *
 * <p>每题显示题干、当时那份选项顺序、你的作答与正确答案，答错的选项标红、正确项标绿，
 * 顶部可切换「全部 / 只看错题」，与考试宝的复盘逻辑一致。
 */
public class ReviewActivity extends BaseActivity {

    private static final String EXTRA_EXAM = "exam_id";

    private ExamRecord record;
    private final List<ExamItem> shown = new ArrayList<>();
    private boolean onlyWrong = false;
    private LinearLayout listBox;
    private LinearLayout filterRow;
    private TextView hintTv;

    public static void start(Context c, long examId) {
        Intent it = new Intent(c, ReviewActivity.class);
        it.putExtra(EXTRA_EXAM, examId);
        c.startActivity(it);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_review);

        record = Db.getExam(getIntent().getLongExtra(EXTRA_EXAM, 0));
        if (record == null) {
            finish();
            return;
        }

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        ((TextView) findViewById(R.id.title)).setText("考试复盘");
        ((TextView) findViewById(R.id.subtitle)).setText(
                record.bankName + " · " + Ui.fmtTime(record.finishedAt));
        ((TextView) findViewById(R.id.scoreTv)).setText(
                Math.round(record.score) + " / " + Math.round(record.full) + " 分");

        listBox = findViewById(R.id.listBox);
        filterRow = findViewById(R.id.filterRow);
        hintTv = findViewById(R.id.hintTv);

        buildFilters();
        renderList();
    }

    private int wrongCount() {
        int n = 0;
        for (ExamItem it : record.items) if (!correct(it)) n++;
        return n;
    }

    private void buildFilters() {
        filterRow.removeAllViews();
        TextView all = Ui.chip(this, "全部 " + record.items.size(), R.attr.tlPrimary, R.attr.tlPrimaryBg);
        TextView wrong = Ui.chip(this, "只看错题 " + wrongCount(), R.attr.tlTextSub, R.attr.tlChipBg);
        all.setOnClickListener(v -> {
            onlyWrong = false;
            refreshFilterStyle(all, wrong);
            renderList();
        });
        wrong.setOnClickListener(v -> {
            onlyWrong = true;
            refreshFilterStyle(wrong, all);
            renderList();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = Ui.dp(this, 8);
        all.setLayoutParams(lp);
        filterRow.addView(all, lp);
        filterRow.addView(wrong);
        refreshFilterStyle(all, wrong);
    }

    private void refreshFilterStyle(TextView active, TextView idle) {
        active.setTextColor(Ui.attrColor(this, R.attr.tlPrimary));
        active.setBackground(Ui.bg(Ui.attrColor(this, R.attr.tlPrimaryBg), Ui.dp(this, 14)));
        active.setTypeface(Typeface.DEFAULT_BOLD);
        idle.setTextColor(Ui.attrColor(this, R.attr.tlTextSub));
        idle.setBackground(Ui.bg(Ui.attrColor(this, R.attr.tlChipBg), Ui.dp(this, 14)));
        idle.setTypeface(Typeface.DEFAULT);
    }

    private void renderList() {
        shown.clear();
        for (ExamItem it : record.items) {
            if (onlyWrong && correct(it)) continue;
            shown.add(it);
        }
        listBox.removeAllViews();
        hintTv.setText(record.done + " / " + record.total + " 已答 · 错 " + wrongCount());

        if (shown.isEmpty()) {
            LinearLayout card = Ui.card(this);
            TextView t = Ui.text(this, onlyWrong ? "没有错题，全部答对了 🎉" : "这场考试没有留下答题卡记录",
                    14, R.attr.tlTextSub, 0);
            card.addView(t);
            listBox.addView(card, cardParams());
            return;
        }

        int index = 0;
        for (ExamItem it : record.items) {
            if (onlyWrong && correct(it)) continue;
            index++;
            listBox.addView(buildRow(it, index), cardParams());
        }
    }

    private LinearLayout.LayoutParams cardParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Ui.dp(this, 8);
        return lp;
    }

    private View buildRow(ExamItem it, int no) {
        boolean ok = correct(it);
        boolean answered = it.answered();

        LinearLayout card = Ui.card(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));

        // 第一行：题号 + 题型 + 结果
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView noTv = Ui.text(this, "第 " + no + " 题 · "
                + QuestionType.SHORT_NAMES[QuestionType.valid(it.type) ? it.type : 0], 12, R.attr.tlTextSub, 0);
        head.addView(noTv, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        String stateText = ok ? "✓ 答对" : (answered ? "✗ 答错" : "— 未作答");
        TextView state = Ui.text(this, stateText, 12,
                ok ? R.attr.tlGreen : (answered ? R.attr.tlRed : R.attr.tlTextSub), Typeface.BOLD);
        head.addView(state);
        card.addView(head);

        // 题干
        TextView content = Ui.text(this, "", 15, R.attr.tlText, 0);
        content.setText(TextUtil.rich(it.content));
        content.setLineSpacing(Ui.dp(this, 2), 1f);
        content.setPadding(0, Ui.dp(this, 6), 0, 0);
        card.addView(content);

        // 选项（有选项时才显示）
        if (!it.options.isEmpty()) {
            TextView opts = Ui.text(this, "", 14, R.attr.tlText, 0);
            opts.setText(optionsSpan(it));
            opts.setLineSpacing(Ui.dp(this, 3), 1f);
            opts.setPadding(0, Ui.dp(this, 8), 0, 0);
            card.addView(opts);
        }

        // 你的答案 / 正确答案
        TextView mine = Ui.text(this, "", 13, R.attr.tlTextSub, 0);
        mine.setText(answerSpan(it));
        mine.setPadding(0, Ui.dp(this, 8), 0, 0);
        card.addView(mine);

        // 解析
        if (it.analysis != null && !it.analysis.trim().isEmpty()) {
            TextView an = Ui.text(this, "", 13, R.attr.tlTextSub, 0);
            SpannableStringBuilder sb = new SpannableStringBuilder("解析：");
            sb.setSpan(new StyleSpan(Typeface.BOLD), 0, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.append(TextUtil.rich(it.analysis));
            an.setText(sb);
            an.setLineSpacing(Ui.dp(this, 2), 1f);
            an.setPadding(0, Ui.dp(this, 6), 0, 0);
            card.addView(an);
        }
        return card;
    }

    /** 选项列表：正确项打 ✓ 标绿加粗，选错的项打 ✗ 标红（排序题不打钩，顺序见答案行） */
    private CharSequence optionsSpan(ExamItem it) {
        boolean letterAnswer = it.type == QuestionType.SINGLE || it.type == QuestionType.MULTI
                || it.type == QuestionType.JUDGE;
        String correctLetters = letterAnswer ? AnswerUtil.extractLetters(it.correct) : "";
        String userLetters = AnswerUtil.extractLetters(it.userAnswer);
        int green = Ui.attrColor(this, R.attr.tlGreen);
        int red = Ui.attrColor(this, R.attr.tlRed);

        SpannableStringBuilder sb = new SpannableStringBuilder();
        for (int i = 0; i < it.options.size(); i++) {
            char letter = (char) ('A' + i);
            boolean isCorrect = correctLetters.indexOf(letter) >= 0;
            boolean pickedWrong = !isCorrect && userLetters.indexOf(letter) >= 0;
            int start = sb.length();
            sb.append(isCorrect ? "✓ " : (pickedWrong ? "✗ " : "    "));
            sb.append(letter).append(". ").append(it.options.get(i));
            if (isCorrect || pickedWrong) {
                sb.setSpan(new ForegroundColorSpan(isCorrect ? green : red), start, sb.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new StyleSpan(Typeface.BOLD), start, sb.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (i < it.options.size() - 1) sb.append("\n");
        }
        return sb;
    }

    /** 「你的答案 …　正确答案 …」：答对时正确项为绿色，答错时你的答案为红色 */
    private CharSequence answerSpan(ExamItem it) {
        boolean ok = correct(it);
        int green = Ui.attrColor(this, R.attr.tlGreen);
        int red = Ui.attrColor(this, R.attr.tlRed);
        String mine = describe(it, it.userAnswer);
        String right = describe(it, it.correct);

        SpannableStringBuilder sb = new SpannableStringBuilder();
        int s0 = sb.length();
        sb.append("你的答案：").append(it.answered() ? mine : "未作答");
        int end = sb.length();
        int color = !it.answered() ? Ui.attrColor(this, R.attr.tlTextSub) : (ok ? green : red);
        sb.setSpan(new ForegroundColorSpan(color), s0, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.setSpan(new StyleSpan(Typeface.BOLD), s0, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);

        sb.append("　　正确答案：");
        int s1 = sb.length();
        sb.append(right);
        sb.setSpan(new ForegroundColorSpan(green), s1, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.setSpan(new StyleSpan(Typeface.BOLD), s1, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return sb;
    }

    /** 把答案字母翻成「B. SYN」这样的可读文本；判断题转「正确 / 错误」 */
    private String describe(ExamItem it, String ans) {
        if (ans == null || ans.trim().isEmpty()) return "未作答";
        if (it.type == QuestionType.JUDGE) {
            String j = AnswerUtil.normalizeJudge(ans);
            if (!j.isEmpty()) return AnswerUtil.judgeText(j);
            return ans;
        }
        if (it.type == QuestionType.SINGLE || it.type == QuestionType.MULTI) {
            String letters = AnswerUtil.extractLetters(ans);
            if (letters.isEmpty() || it.options.isEmpty()) return ans;
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < letters.length(); i++) {
                if (i > 0) sb.append("  ");
                int idx = letters.charAt(i) - 'A';
                sb.append(letters.charAt(i));
                if (idx >= 0 && idx < it.options.size()) {
                    sb.append(". ").append(it.options.get(idx));
                }
            }
            return sb.toString();
        }
        if (it.type == QuestionType.SORT) {
            // 排序题的字母顺序本身是答案，不能再升序化
            StringBuilder sb = new StringBuilder();
            String up = ans.toUpperCase();
            for (int i = 0; i < up.length(); i++) {
                char c = up.charAt(i);
                if (c >= 'A' && c <= 'F' && sb.indexOf(String.valueOf(c)) < 0) {
                    if (sb.length() > 0) sb.append(" → ");
                    sb.append(c);
                }
            }
            return sb.length() == 0 ? ans : sb.toString();
        }
        return ans;
    }

    /** 判分：与考试时的判定口径一致 */
    private boolean correct(ExamItem it) {
        if (!it.answered()) return false;
        String u = it.userAnswer.trim();
        switch (it.type) {
            case QuestionType.SINGLE:
                return u.substring(0, 1).equalsIgnoreCase(singleLetter(it.correct));
            case QuestionType.JUDGE:
                String uj = AnswerUtil.normalizeJudge(u);
                String cj = AnswerUtil.normalizeJudge(it.correct);
                return !uj.isEmpty() && uj.equals(cj);
            case QuestionType.MULTI:
                return AnswerUtil.matchMulti(u, it.correct);
            case QuestionType.SORT:
                return AnswerUtil.matchSort(u, it.correct);
            default:
                return AnswerUtil.matchFill(u, it.correct);
        }
    }

    private String singleLetter(String answer) {
        String letters = AnswerUtil.extractLetters(answer);
        return letters.isEmpty() ? answer.trim() : letters.substring(0, 1);
    }
}
