/*
 * 题练星（TiLianXing）— 完全离线的本地题库刷题应用
 * 源码说明、题库格式与构建方式见仓库根目录 README.md
 */

package com.tilianxing.quiz.ui;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.os.Handler;
import android.util.SparseArray;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.tilianxing.quiz.R;
import com.tilianxing.quiz.core.AnswerUtil;
import com.tilianxing.quiz.core.AnswerRule;
import com.tilianxing.quiz.core.OptionShuffler;
import com.tilianxing.quiz.core.QuestionType;
import com.tilianxing.quiz.data.Db;
import com.tilianxing.quiz.data.Prefs;
import com.tilianxing.quiz.data.Question;
import com.tilianxing.quiz.ui.dialog.AnswerSheetDialog;
import com.tilianxing.quiz.ui.dialog.ConfirmDialog;
import com.tilianxing.quiz.ui.dialog.InputDialog;
import com.tilianxing.quiz.ui.dialog.TextEditDialog;
import com.tilianxing.quiz.util.ShareUtil;
import com.tilianxing.quiz.util.SoundFx;
import com.tilianxing.quiz.util.TextUtil;
import com.tilianxing.quiz.util.Ui;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 刷题核心引擎：顺序/随机/背题/错题重做/收藏/专项 统一入口。
 * 传入题目 id 列表驱动；作答即时判分，写入记录与错题本。
 */
public class PracticeActivity extends BaseActivity {

    public static final int MODE_PRACTICE = 0;
    public static final int MODE_RECITE = 1;
    public static final int MODE_WRONG = 2;

    /** 切题动画方向 */
    private static final int SLIDE_NONE = 0;
    private static final int SLIDE_NEXT = 1; // 新题从右侧滑入
    private static final int SLIDE_PREV = 2; // 新题从左侧滑入

    private static final String EXTRA_IDS = "ids";
    private static final String EXTRA_START = "start";
    private static final String EXTRA_MODE = "mode";
    private static final String EXTRA_BANK = "bank";
    private static final String EXTRA_TITLE = "title";
    private static final String EXTRA_PROGRESS = "progress";
    /** 是否回填历史「已答」状态（顺序练习/背题/专项开启） */
    private static final String EXTRA_RESTORE = "restore";

    private long[] ids;
    private int cur;
    private int mode;
    private long bankId;
    private String titleText = "";
    private boolean saveProgress;
    /** 重进练习时是否把数据库里已有的作答回填成「已答」并锁定 */
    private boolean restoreAnswered;

    private final Handler handler = new Handler();
    private final long sessionSeed = System.currentTimeMillis();
    private final Map<Long, Question> qCache = new HashMap<>();
    private final Map<Long, OptionShuffler.Shuffled> shuffledCache = new HashMap<>();
    private final Map<Long, String> displayAnswerCache = new HashMap<>();
    private final SparseArray<String> userAnswers = new SparseArray<>();
    private final Set<Long> answeredSet = new HashSet<>();
    private final Map<Long, Boolean> correctMap = new HashMap<>();
    private final Set<Long> sessionWrong = new HashSet<>();
    private int sessionAnswered = 0;
    private int sessionCorrectCount = 0;
    private long currentQid = -1;
    /** 背题模式：当前题答案是否已显示 */
    private boolean reciteRevealed;
    /** 左右滑动切题手势 */
    private GestureDetector gestureDetector;

    private TextView counterTv, contentTv, verdict, answerTv, analysisTv, btnReveal;
    private LinearLayout headChips, optionsBox, resultCard, analysisCard, fillBox, shortBox;
    private EditText fillEt, shortEt;
    private TextView btnFillSubmit, btnShortSubmit, btnMultiConfirm;
    private TextView btnShare, btnSheet, btnFav, btnFlag, btnPrev, btnNext;
    /** 当前题目展示用的选项顺序（分享时保持一致） */
    private List<String> currentOpts = new ArrayList<>();

    public static void startPractice(Context c, long bankId, List<Long> qids, int start,
                                     int mode, String title, boolean saveProgress) {
        startPractice(c, bankId, qids, start, mode, title, saveProgress, false);
    }

    /**
     * @param restoreAnswered 是否回填历史作答（顺序练习/背题/专项开启；随机、错题重练、收藏、考试不开启）
     */
    public static void startPractice(Context c, long bankId, List<Long> qids, int start,
                                     int mode, String title, boolean saveProgress,
                                     boolean restoreAnswered) {
        if (qids == null || qids.isEmpty()) return;
        long[] arr = new long[qids.size()];
        for (int i = 0; i < arr.length; i++) arr[i] = qids.get(i);
        Intent it = new Intent(c, PracticeActivity.class);
        it.putExtra(EXTRA_IDS, arr);
        it.putExtra(EXTRA_START, Math.max(0, Math.min(start, arr.length - 1)));
        it.putExtra(EXTRA_MODE, mode);
        it.putExtra(EXTRA_BANK, bankId);
        it.putExtra(EXTRA_TITLE, title == null ? "" : title);
        it.putExtra(EXTRA_PROGRESS, saveProgress);
        it.putExtra(EXTRA_RESTORE, restoreAnswered);
        c.startActivity(it);
    }

    /**
     * 背题模式固定乱序：以题库为种子打乱题目顺序——
     * 同一题库每次进入顺序相同（「从上次继续」的位置依然有效），又能避免顺序记忆。
     * 由入口调用（BankHome / 收藏背题），PracticeActivity 内不再重复打乱。
     */
    public static void reciteShuffle(long[] ids, long bankId) {
        if (ids == null || ids.length < 2) return;
        java.util.Random rnd = new java.util.Random(bankId * 31L + 17);
        for (int i = ids.length - 1; i > 0; i--) {
            int j = rnd.nextInt(i + 1);
            long t = ids[i];
            ids[i] = ids[j];
            ids[j] = t;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_practice);

        ids = getIntent().getLongArrayExtra(EXTRA_IDS);
        if (ids == null) ids = new long[0];
        cur = Math.max(0, Math.min(getIntent().getIntExtra(EXTRA_START, 0), Math.max(0, ids.length - 1)));
        mode = getIntent().getIntExtra(EXTRA_MODE, MODE_PRACTICE);
        bankId = getIntent().getLongExtra(EXTRA_BANK, 0);
        titleText = getIntent().getStringExtra(EXTRA_TITLE);
        if (titleText == null) titleText = "";
        saveProgress = getIntent().getBooleanExtra(EXTRA_PROGRESS, false);
        restoreAnswered = getIntent().getBooleanExtra(EXTRA_RESTORE, false);
        if (restoreAnswered) restoreAllAnswered();

        TextView titleTv = findViewById(R.id.title);
        counterTv = findViewById(R.id.counter);
        headChips = findViewById(R.id.headChips);
        contentTv = findViewById(R.id.content);
        optionsBox = findViewById(R.id.options);
        fillBox = findViewById(R.id.fillBox);
        fillEt = findViewById(R.id.fillEt);
        btnFillSubmit = findViewById(R.id.btnFillSubmit);
        shortBox = findViewById(R.id.shortBox);
        shortEt = findViewById(R.id.shortEt);
        btnShortSubmit = findViewById(R.id.btnShortSubmit);
        btnMultiConfirm = findViewById(R.id.btnMultiConfirm);
        resultCard = findViewById(R.id.resultCard);
        verdict = findViewById(R.id.verdict);
        answerTv = findViewById(R.id.answerTv);
        btnReveal = findViewById(R.id.btnReveal);
        analysisCard = findViewById(R.id.analysisCard);
        analysisTv = findViewById(R.id.analysisTv);
        btnSheet = findViewById(R.id.btnSheet);
        btnShare = findViewById(R.id.btnShare);
        btnFav = findViewById(R.id.btnFav);
        btnFlag = findViewById(R.id.btnFlag);
        btnPrev = findViewById(R.id.btnPrev);
        btnNext = findViewById(R.id.btnNext);

        titleTv.setText(titleText.isEmpty() ? "刷题" : titleText);
        if (mode == MODE_RECITE) btnMultiConfirm.setVisibility(View.GONE);

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        btnPrev.setOnClickListener(v -> {
            if (cur > 0) {
                cur--;
                render(SLIDE_PREV);
            }
        });
        btnNext.setOnClickListener(v -> next());
        btnFav.setOnClickListener(v -> toggleFav());
        btnShare.setOnClickListener(v -> shareCurrent());
        // 答案卡 / 解析卡长按：修改答案、编辑解析、重做本题（不占用界面空间）
        resultCard.setOnLongClickListener(v -> {
            showQuestionMenu();
            return true;
        });
        answerTv.setOnLongClickListener(v -> {
            showQuestionMenu();
            return true;
        });
        analysisCard.setOnLongClickListener(v -> {
            showQuestionMenu();
            return true;
        });
        analysisTv.setOnLongClickListener(v -> {
            showQuestionMenu();
            return true;
        });
        btnFlag.setOnClickListener(v -> toggleFlag());
        btnReveal.setOnClickListener(v -> toggleReciteAnswer());
        btnSheet.setOnClickListener(v -> showSheet());
        btnFillSubmit.setOnClickListener(v -> submitFill());
        btnShortSubmit.setOnClickListener(v -> showShortAnswer());
        btnMultiConfirm.setOnClickListener(v -> submitMulti());

        // 左右滑动切题（只旁路识别，不拦截点击与上下滚动）
        gestureDetector = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                if (e1 == null || e2 == null) return false;
                float dx = e2.getX() - e1.getX();
                float dy = e2.getY() - e1.getY();
                int min = Ui.dp(PracticeActivity.this, 80);
                if (Math.abs(dx) > Math.abs(dy) * 1.5f && Math.abs(dx) > min) {
                    if (dx < 0) {
                        next(); // 左滑：下一题
                    } else if (cur > 0) {
                        cur--;  // 右滑：上一题
                        render(SLIDE_PREV);
                    }
                    return true;
                }
                return false;
            }
        });

        render();
    }

    /** 手势总入口：旁路识别手势，不消费任何事件（点击/滚动不受影响） */
    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (gestureDetector != null) gestureDetector.onTouchEvent(ev);
        return super.dispatchTouchEvent(ev);
    }

    private void next() {
        if (cur >= ids.length - 1) {
            showSummary();
            return;
        }
        cur++;
        render(SLIDE_NEXT);
    }

    // ---------------- 渲染 ----------------

    private Question getQ(long id) {
        Question q = qCache.get(id);
        if (q == null) {
            q = Db.getQuestion(id);
            if (q != null) qCache.put(id, q);
        }
        return q;
    }

    private void render() {
        render(SLIDE_NONE);
    }

    private void render(int slide) {
        if (ids.length == 0) {
            finish();
            return;
        }
        Question q = getQ(ids[cur]);
        currentQid = q.id;
        if (saveProgress && (mode == MODE_PRACTICE || mode == MODE_RECITE)) {
            Db.setProgress(bankId, q.id);
        }
        counterTv.setText((cur + 1) + " / " + ids.length);

        headChips.removeAllViews();
        headChips.addView(Ui.chip(this, QuestionType.SHORT_NAMES[q.type],
                R.attr.tlPrimary, R.attr.tlPrimaryBg));
        if (q.category != null && !q.category.isEmpty()) {
            TextView cat = Ui.chip(this, q.category, R.attr.tlTextSub, R.attr.tlChipBg);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = Ui.dp(this, 6);
            cat.setLayoutParams(lp);
            headChips.addView(cat);
        }

        contentTv.setText(TextUtil.rich(q.content));
        renderImages(q);
        resultCard.setVisibility(View.GONE);
        analysisCard.setVisibility(View.GONE);
        fillBox.setVisibility(View.GONE);
        shortBox.setVisibility(View.GONE);
        btnMultiConfirm.setVisibility(View.GONE);
        fillEt.setText("");
        shortEt.setText("");
        boolean answered = answeredSet.contains(q.id);
        if (!answered && restoreAnswered) answered = restoreAnsweredState(q.id);
        boolean recite = mode == MODE_RECITE;
        if (q.type == QuestionType.FILL && !answered && !recite) {
            fillBox.setVisibility(View.VISIBLE);
        } else if ((q.type == QuestionType.SHORT || q.type == QuestionType.LOOK) && !answered && !recite) {
            shortBox.setVisibility(View.VISIBLE);
        } else if (q.type == QuestionType.SORT && !answered && !recite) {
            // 排序题：显示「重新排序」按钮，按点击顺序排号，排满自动判
            btnMultiConfirm.setVisibility(View.VISIBLE);
            btnMultiConfirm.setText("重新排序");
        }

        buildOptions(q);

        if (recite) {
            showAnswerPanel(q, null, null);
        } else if (answered) {
            showAnswerPanel(q, userAnswers.get((int) q.id),
                    Boolean.TRUE.equals(correctMap.get(q.id)));
        }
        updateFavText();
        updateFlagText();
        applySlideAnim(slide);
    }

    /** 切题动画：新内容从滑动方向滑入 + 淡入；同时滚动回顶部 */
    private void applySlideAnim(int slide) {
        ScrollView sv = findViewById(R.id.scroll);
        View body = sv == null ? null : (View) sv.getChildAt(0);
        if (body == null) return;
        sv.scrollTo(0, 0);
        if (slide == SLIDE_NONE) {
            body.setTranslationX(0f);
            body.setAlpha(1f);
            return;
        }
        View root = findViewById(android.R.id.content);
        float w = Math.max(240f, root == null ? 240f : root.getWidth() * 0.35f);
        body.setTranslationX(slide == SLIDE_NEXT ? w : -w);
        body.setAlpha(0.35f);
        body.animate()
                .translationX(0f)
                .alpha(1f)
                .setDuration(220)
                .setInterpolator(new DecelerateInterpolator())
                .start();
    }

    /** 题干配图（看图题 / docx 表格贴图通用） */
    private void renderImages(Question q) {
        LinearLayout imgBox = findViewById(R.id.imgBox);
        imgBox.removeAllViews();
        if (q.imgPaths == null || q.imgPaths.isEmpty()) {
            imgBox.setVisibility(View.GONE);
            return;
        }
        int shown = 0;
        for (String rel : q.imgPaths) {
            File f = Db.imgFile(rel);
            if (f == null || !f.exists()) continue;
            Bitmap bm = BitmapFactory.decodeFile(f.getAbsolutePath());
            if (bm == null) continue;
            ImageView iv = new ImageView(this);
            iv.setImageBitmap(bm);
            iv.setAdjustViewBounds(true);
            iv.setMaxHeight(Ui.dp(this, 360));
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Ui.dp(this, 10);
            iv.setLayoutParams(lp);
            iv.setBackground(Ui.bgStroke(this, Ui.attrColor(this, R.attr.tlSurface),
                    Ui.attrColor(this, R.attr.tlStroke), Ui.dp(this, 12)));
            imgBox.addView(iv);
            shown++;
        }
        imgBox.setVisibility(shown > 0 ? View.VISIBLE : View.GONE);
    }

    private void buildOptions(Question q) {
        optionsBox.removeAllViews();
        boolean shuffle = Prefs.shuffleOpts() && !OptionShuffler.shouldSkip(q.type, q.options.size());
        List<String> opts = q.options;
        String dispAnswer = q.answer;
        if (shuffle) {
            OptionShuffler.Shuffled sh = shuffledCache.get(q.id);
            if (sh == null) {
                sh = OptionShuffler.shuffle(q.options, q.answer, sessionSeed + q.id);
                shuffledCache.put(q.id, sh);
            }
            opts = sh.options;
            dispAnswer = sh.answer;
        }
        displayAnswerCache.put(q.id, dispAnswer);
        currentOpts = new ArrayList<>(opts);
        for (int i = 0; i < opts.size(); i++) {
            char letter = (char) ('A' + i);
            OptionView ov = new OptionView(this, letter, opts.get(i));
            optionsBox.addView(ov);
        }
    }

    private OptionView optionAt(int index) {
        return (OptionView) optionsBox.getChildAt(index);
    }

    // ---------------- 作答 ----------------

    /** 单选/判断：点选即判 */
    private void answerSingle(char letter) {
        Question q = getQ(ids[cur]);
        judge(q, String.valueOf(letter), AnswerUtil.matchSingle(String.valueOf(letter),
                displayAnswerCache.get(q.id)));
    }

    /** 多选：勾选后点确认；排序题：该按钮作为「重新排序」 */
    private void submitMulti() {
        Question q = getQ(ids[cur]);
        if (q.type == QuestionType.SORT) {
            resetSort();
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < optionsBox.getChildCount(); i++) {
            OptionView ov = (OptionView) optionsBox.getChildAt(i);
            if (ov.selected) sb.append(ov.letter);
        }
        if (sb.length() == 0) {
            Ui.toast(this, "请先选择选项");
            return;
        }
        String u = sb.toString();
        judge(q, u, AnswerUtil.matchMulti(u, displayAnswerCache.get(q.id)));
        // 已判定，收起确认按钮，避免重复提交造成困惑
        btnMultiConfirm.setVisibility(View.GONE);
    }

    /** 排序题：清空排号重新排 */
    private void resetSort() {
        for (int i = 0; i < optionsBox.getChildCount(); i++) {
            OptionView ov = optionAt(i);
            ov.sortNo = -1;
            ov.setState(OptionView.STATE_NORMAL);
        }
    }

    /** 排序题：按点击顺序排号，排满自动判 */
    private void onSortClick(OptionView clicked) {
        Question q = getQ(ids[cur]);
        if (mode == MODE_RECITE || answeredSet.contains(q.id)) return;
        if (clicked.sortNo > 0) return; // 已排过；需重排请点「重新排序」
        int next = 1;
        for (int i = 0; i < optionsBox.getChildCount(); i++) {
            OptionView ov = optionAt(i);
            if (ov.sortNo > 0) next = Math.max(next, ov.sortNo + 1);
        }
        clicked.sortNo = next;
        clicked.setState(OptionView.STATE_SELECTED);
        if (next >= optionsBox.getChildCount()) {
            char[] seq = new char[optionsBox.getChildCount()];
            for (int i = 0; i < optionsBox.getChildCount(); i++) {
                OptionView ov = optionAt(i);
                seq[Math.max(0, ov.sortNo) - 1] = ov.letter;
            }
            String u = new String(seq);
            judge(q, u, AnswerUtil.matchSort(u, displayAnswerCache.get(q.id)));
        }
    }

    /** 填空：输入后点提交 */
    private void submitFill() {
        Question q = getQ(ids[cur]);
        String input = fillEt.getText().toString().trim();
        if (input.isEmpty()) {
            Ui.toast(this, "请先输入答案");
            return;
        }
        judge(q, input, AnswerUtil.matchFill(input, q.answer));
    }

    /** 简答：查看参考答案 + 自评 */
    private void showShortAnswer() {
        Question q = getQ(ids[cur]);
        String input = shortEt.getText().toString().trim();
        new AlertDialog.Builder(this)
                .setTitle("参考答案")
                .setMessage(q.answer == null || q.answer.isEmpty()
                        ? "（未提供参考答案）" : TextUtil.rich(q.answer))
                .setPositiveButton("我答对了", (d, w) -> judge(q, input, true))
                .setNegativeButton("我答错了", (d, w) -> judge(q, input, false))
                .setNeutralButton("返回", null)
                .show();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        SoundFx.release();
    }

    /** 判分落库 */
    private void judge(Question q, String userAnswer, boolean correct) {
        if (answeredSet.contains(q.id)) return;
        answeredSet.add(q.id);
        userAnswers.put((int) q.id, userAnswer == null ? "" : userAnswer);
        correctMap.put(q.id, correct);
        sessionAnswered++;
        if (correct) {
            sessionCorrectCount++;
        } else {
            sessionWrong.add(q.id);
        }
        if (Prefs.haptic()) {
            findViewById(R.id.content).performHapticFeedback(
                    correct ? HapticFeedbackConstants.VIRTUAL_KEY : HapticFeedbackConstants.LONG_PRESS);
        }
        SoundFx.play(correct);
        boolean forceResolve = mode == MODE_WRONG || Prefs.wrongAutoRemove();
        Db.addRecord(q.bankId, q.id, 0, userAnswer, correct, forceResolve);
        showAnswerPanel(q, userAnswer, correct);
        if (correct && Prefs.autoNext()) {
            final int pos = cur;
            final long qid = q.id;
            handler.postDelayed(() -> {
                if (cur == pos && currentQid == qid && answeredSet.contains(qid) && cur < ids.length - 1) {
                    next();
                }
            }, 900);
        }
    }

    /** 展示判定 / 参考答案 */
    private void showAnswerPanel(Question q, String userAnswer, Boolean correct) {
        resultCard.setVisibility(View.VISIBLE);
        String dispAnswer = displayAnswerCache.get(q.id);
        if (correct != null) {
            boolean ok = correct;
            resultCard.setBackground(Ui.bg(Ui.attrColor(this, ok ? R.attr.tlGreenBg : R.attr.tlRedBg),
                    Ui.dp(this, 14)));
            verdict.setTextColor(Ui.attrColor(this, ok ? R.attr.tlGreen : R.attr.tlRed));
            verdict.setText(ok ? "回答正确 ✓" : "回答错误 ✗");
            StringBuilder sb = new StringBuilder("正确答案：" + answerDisplay(q, dispAnswer));
            if (userAnswer != null && !userAnswer.isEmpty()) {
                sb.insert(0, "你的答案：" + userAnswer + "\n");
            }
            answerTv.setText(TextUtil.rich(sb.toString()));
        } else {
            resultCard.setBackground(Ui.bg(Ui.attrColor(this, R.attr.tlPrimaryBg), Ui.dp(this, 14)));
            verdict.setTextColor(Ui.attrColor(this, R.attr.tlPrimary));
            verdict.setText("背题模式 · 先回忆再看答案");
            answerTv.setText(TextUtil.rich("正确答案：" + answerDisplay(q, dispAnswer)));
            // 背题模式：显隐状态全局记忆——选择「显示」后后续所有题都显示
            answerTv.setVisibility(reciteRevealed ? View.VISIBLE : View.GONE);
            btnReveal.setText(reciteRevealed ? "隐藏答案 ▴" : "显示答案 ▾");
            btnReveal.setVisibility(View.VISIBLE);
        }
        answerTv.setTextColor(Ui.attrColor(this, R.attr.tlText));
        if (q.analysis != null && !q.analysis.isEmpty()) {
            analysisTv.setText(TextUtil.rich(q.analysis));
            boolean show = correct != null || reciteRevealed;
            analysisCard.setVisibility(show ? View.VISIBLE : View.GONE);
        }
        if (correct != null) {
            answerTv.setVisibility(View.VISIBLE);
            btnReveal.setVisibility(View.GONE);
            highlightOptions(q, userAnswer, correct);
        }
    }

    private String answerDisplay(Question q, String dispAnswer) {
        if (q.type == QuestionType.JUDGE) {
            return AnswerUtil.judgeText(AnswerUtil.normalizeJudge(dispAnswer));
        }
        if (q.type == QuestionType.FILL || q.type == QuestionType.SHORT || q.type == QuestionType.LOOK) {
            return q.answer == null ? "" : q.answer;
        }
        if (q.type == QuestionType.SORT) {
            String seq = AnswerUtil.extractSequence(dispAnswer);
            if (seq.isEmpty()) return dispAnswer == null ? "" : dispAnswer;
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < seq.length(); i++) {
                if (i > 0) sb.append(" → ");
                sb.append(seq.charAt(i));
            }
            return sb.toString();
        }
        StringBuilder sb = new StringBuilder();
        for (char c : AnswerUtil.extractLetters(dispAnswer).toCharArray()) {
            int idx = c - 'A';
            if (idx >= 0 && idx < q.options.size()) {
                if (sb.length() > 0) sb.append("  ");
                sb.append(c).append(". ").append(q.options.get(idx));
            }
        }
        return sb.toString();
    }

    private void highlightOptions(Question q, String userAnswer, boolean correct) {
        if (q.type == QuestionType.SORT) {
            // 排序题：按“用户顺序中位置与正确顺序一致”逐项高亮
            String u = AnswerUtil.extractSequence(userAnswer == null ? "" : userAnswer);
            String a = AnswerUtil.extractSequence(displayAnswerCache.get(q.id));
            for (int i = 0; i < optionsBox.getChildCount(); i++) {
                OptionView ov = optionAt(i);
                int userPos = u.indexOf(ov.letter);
                int correctPos = a.indexOf(ov.letter);
                ov.setState(userPos == correctPos ? OptionView.STATE_CORRECT : OptionView.STATE_WRONG);
            }
            return;
        }
        Set<Character> correctLetters = new HashSet<>();
        for (char c : AnswerUtil.extractLetters(displayAnswerCache.get(q.id)).toCharArray()) {
            correctLetters.add(c);
        }
        Set<Character> userLetters = new HashSet<>();
        for (char c : AnswerUtil.extractLetters(userAnswer).toCharArray()) userLetters.add(c);
        for (int i = 0; i < optionsBox.getChildCount(); i++) {
            OptionView ov = optionAt(i);
            if (correctLetters.contains(ov.letter)) ov.setState(OptionView.STATE_CORRECT);
            else if (userLetters.contains(ov.letter)) ov.setState(OptionView.STATE_WRONG);
            else ov.setState(OptionView.STATE_DIM);
        }
    }

    // ---------------- 分享 / 改答案 / 改解析 / 重做 ----------------

    /** 分享当前题目：先选「不带答案」还是「带答案与解析」 */
    private void shareCurrent() {
        Question q = getQ(ids[cur]);
        boolean answered = answeredSet.contains(q.id);
        String userAnswer = answered ? userAnswers.get((int) q.id) : null;
        Boolean correct = answered ? Boolean.TRUE.equals(correctMap.get(q.id)) : null;
        ShareUtil.showChooser(this, q, bankName(), cur + 1, ids.length,
                currentOpts, displayAnswerCache.get(q.id), userAnswer, correct);
    }

    /** 从数据库回填「已答」状态；返回该题是否已答过 */
    private boolean restoreAnsweredState(long qid) {
        Db.LastAnswer a = Db.lastAnswer(qid);
        if (a == null) return false;
        answeredSet.add(qid);
        userAnswers.put((int) qid, a.userAnswer);
        correctMap.put(qid, a.correct);
        return true;
    }

    /** 一次性回填整组题目的「已答」状态（答题卡的计数要准确） */
    private void restoreAllAnswered() {
        List<Long> all = new ArrayList<>(ids.length);
        for (long id : ids) all.add(id);
        Map<Long, Db.LastAnswer> map = Db.lastAnswers(all);
        for (Map.Entry<Long, Db.LastAnswer> e : map.entrySet()) {
            long qid = e.getKey();
            answeredSet.add(qid);
            userAnswers.put((int) qid, e.getValue().userAnswer);
            correctMap.put(qid, e.getValue().correct);
        }
    }

    /** 长按答案卡 / 解析卡弹出的操作菜单（按钮不常驻界面） */
    private void showQuestionMenu() {
        if (ids.length == 0) return;
        final Question q = getQ(ids[cur]);
        if (q == null) return;
        new AlertDialog.Builder(this)
                .setTitle("题目操作")
                .setItems(new CharSequence[]{"修改正确答案", "编辑解析", "重做本题"},
                        (d, which) -> {
                            if (which == 0) editAnswer(q);
                            else if (which == 1) editAnalysis(q);
                            else redoQuestion(q);
                        })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 修改正确答案：输入 → 校验/规范 → 二次确认 → 立即入库并按新答案重判历史记录 */
    private void editAnswer(final Question q) {
        final String old = q.answer == null ? "" : q.answer;
        InputDialog.show(this, "修改正确答案", old, answerHint(q.type), input -> {
            final AnswerRule.Check ck = AnswerRule.check(q.type, input,
                    q.options == null ? 0 : q.options.size());
            if (!ck.ok()) {
                Ui.toast(this, ck.error);
                return;
            }
            if (ck.answer.equals(old) && ck.type == q.type) {
                Ui.toast(this, "答案没有变化");
                return;
            }
            StringBuilder msg = new StringBuilder();
            msg.append("原答案：").append(old.isEmpty() ? "（空）" : old).append('\n');
            msg.append("新答案：").append(ck.answer);
            if (ck.type != q.type) {
                msg.append("\n题型：").append(QuestionType.NAMES[q.type])
                        .append(" → ").append(QuestionType.NAMES[ck.type]);
            }
            msg.append("\n\n");
            if (ck.warning != null) msg.append("⚠ ").append(ck.warning).append("\n\n");
            msg.append("修改后，本题已有的作答记录会按新答案重新判定")
                    .append("（你当时选的答案保持不变），正确率与错题本会随之更新。确定修改？");
            ConfirmDialog.show(this, "确认修改答案", msg.toString(),
                    "确定修改", () -> applyAnswerEdit(q, ck.answer, ck.type));
        });
    }

    private String answerHint(int type) {
        switch (type) {
            case QuestionType.SINGLE:
                return "如 C";
            case QuestionType.MULTI:
                return "如 ABD";
            case QuestionType.JUDGE:
                return "对 或 错";
            case QuestionType.FILL:
                return "多个可选答案用 || 分隔";
            case QuestionType.SORT:
                return "正确顺序字母串，如 CBA";
            default:
                return "参考答案文本";
        }
    }

    private void applyAnswerEdit(Question q, String newAnswer, int newType) {
        Db.updateAnswer(q.id, newAnswer);
        if (newType != q.type) Db.updateType(q.id, newType);
        Db.rejudgeQuestion(q.id);
        qCache.remove(q.id);
        displayAnswerCache.remove(q.id);
        shuffledCache.remove(q.id);
        Question fresh = getQ(q.id);
        if (fresh == null) return;
        Db.LastAnswer la = Db.lastAnswer(fresh.id);
        if (la != null) {
            answeredSet.add(fresh.id);
            userAnswers.put((int) fresh.id, la.userAnswer);
            correctMap.put(fresh.id, la.correct);
        }
        render();
        Ui.toast(this, "答案已更新");
    }

    /** 编辑解析：多行编辑 → 立即入库 */
    private void editAnalysis(final Question q) {
        final String old = q.analysis == null ? "" : q.analysis;
        TextEditDialog.show(this, "编辑解析", "留空表示没有解析", old, 4, input -> {
            final String v = input == null ? "" : input.trim();
            if (v.equals(old)) return;
            Db.updateAnalysis(q.id, v);
            qCache.remove(q.id);
            Question fresh = getQ(q.id);
            if (fresh == null) return;
            if (v.isEmpty()) {
                analysisCard.setVisibility(View.GONE);
            } else {
                analysisTv.setText(TextUtil.rich(v));
                analysisCard.setVisibility(View.VISIBLE);
            }
            Ui.toast(this, "解析已保存");
        });
    }

    /** 重做本题：清空该题作答记录与错题标记 */
    private void redoQuestion(final Question q) {
        ConfirmDialog.show(this, "重做本题",
                "将清除这道题的作答记录与错题标记，回到未作答状态"
                        + "（正确答案和解析不受影响）。确定？",
                "确定重做", () -> {
                    Db.resetQuestion(q.id);
                    answeredSet.remove(q.id);
                    userAnswers.remove((int) q.id);
                    correctMap.remove(q.id);
                    sessionWrong.remove(q.id);
                    render();
                    Ui.toast(this, "已回到未作答");
                });
    }

    private String bankName() {
        for (com.tilianxing.quiz.data.Bank b : Db.listBanks()) {
            if (b.id == bankId) return b.name;
        }
        return "";
    }

    // ---------------- 收藏 / 标记 / 答题卡 ----------------

    private void toggleFav() {
        Question q = getQ(ids[cur]);
        boolean now = Db.toggleFav(q.bankId, q.id);
        Ui.toast(this, now ? "已加入收藏" : "已取消收藏");
        updateFavText();
    }

    private void updateFavText() {
        Question q = getQ(ids[cur]);
        boolean fav = Db.isFav(q.id);
        // 按钮是蓝底实心，文字统一保持白色，只用 ★/☆ 表示状态
        btnFav.setText(fav ? "★ 已收藏" : "☆ 收藏");
        btnFav.setTextColor(Ui.attrColor(this, R.attr.tlOnPrimary));
    }

    private void toggleFlag() {
        Question q = getQ(ids[cur]);
        boolean newFlag = !q.flagged;
        Db.setFlag(q.id, newFlag);
        Ui.toast(this, newFlag ? "已标记为疑错题（可在题库浏览中查看）" : "已取消疑错标记");
        updateFlagText();
    }

    private void updateFlagText() {
        Question q = getQ(ids[cur]);
        q.flagged = Db.getQuestion(q.id).flagged;
        btnFlag.setText(q.flagged ? "⚑ 已标记" : "⚑ 疑错");
        // 已标记：橙底 + 白字；未标记：浅灰底 + 次要字色（纯黑主题下也不会看不见）
        btnFlag.setTextColor(q.flagged ? 0xFFFFFFFF : Ui.attrColor(this, R.attr.tlTextSub));
        btnFlag.setBackground(Ui.bg(q.flagged
                ? Ui.attrColor(this, R.attr.tlOrange)
                : Ui.attrColor(this, R.attr.tlChipBg), Ui.dp(this, 14)));
    }

    /** 背题模式：显示 / 隐藏答案 */
    private void toggleReciteAnswer() {
        if (mode != MODE_RECITE || ids.length == 0) return;
        reciteRevealed = !reciteRevealed;
        Question q = getQ(ids[cur]);
        answerTv.setVisibility(reciteRevealed ? View.VISIBLE : View.GONE);
        boolean hasAnalysis = q.analysis != null && !q.analysis.isEmpty();
        analysisCard.setVisibility(reciteRevealed && hasAnalysis ? View.VISIBLE : View.GONE);
        btnReveal.setText(reciteRevealed ? "隐藏答案 ▴" : "显示答案 ▾");
    }

    private void showSheet() {
        int n = ids.length;
        int[] states = new int[n];
        for (int i = 0; i < n; i++) {
            if (answeredSet.contains(ids[i])) {
                states[i] = Boolean.TRUE.equals(correctMap.get(ids[i])) ? 1 : 2;
            }
        }
        AnswerSheetDialog.show(this, n, cur, states,
                "答题卡（已答 " + answeredSet.size() + "/" + n + "）", pos -> {
                    int from = cur;
                    cur = pos;
                    render(from <= pos ? SLIDE_NEXT : SLIDE_PREV);
                });
    }

    /** 练习完成小结 */
    private void showSummary() {
        int rate = sessionAnswered <= 0 ? 0 : Math.round(sessionCorrectCount * 100f / sessionAnswered);
        AlertDialog d = new AlertDialog.Builder(this)
                .setTitle("练习完成")
                .setMessage("本次作答 " + sessionAnswered + " 题\n答对 " + sessionCorrectCount + " 题\n正确率 " + rate + "%")
                .setPositiveButton("完成", (dd, w) -> finish())
                .create();
        if (!sessionWrong.isEmpty()) {
            d.setButton(AlertDialog.BUTTON_NEUTRAL, "重练错题", (dd, w) -> {
                List<Long> wrongIds = new ArrayList<>(sessionWrong);
                startPractice(this, bankId, wrongIds, 0, MODE_WRONG, "错题重练", false);
                finish();
            });
        }
        d.show();
    }

    // ---------------- 选项视图 ----------------

    private class OptionView extends LinearLayout {
        static final int STATE_NORMAL = 0;
        static final int STATE_SELECTED = 1;
        static final int STATE_CORRECT = 2;
        static final int STATE_WRONG = 3;
        static final int STATE_DIM = 4;

        final char letter;
        final TextView letterTv;
        final TextView textTv;
        boolean selected;
        /** 排序题点击顺序号（-1 未排） */
        int sortNo = -1;

        OptionView(Context c, char letter, String text) {
            super(c);
            this.letter = letter;
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            int pad = Ui.dp(c, 12);
            setPadding(pad, Ui.dp(c, 10), pad, Ui.dp(c, 10));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Ui.dp(c, 8);
            setLayoutParams(lp);

            letterTv = new TextView(c);
            letterTv.setText(String.valueOf(letter));
            letterTv.setTextSize(14);
            letterTv.setTextColor(Ui.attrColor(c, R.attr.tlTextSub));
            letterTv.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams lpL = new LinearLayout.LayoutParams(Ui.dp(c, 30), Ui.dp(c, 30));
            letterTv.setLayoutParams(lpL);
            addView(letterTv);

            textTv = new TextView(c);
            textTv.setText(TextUtil.rich(text));
            textTv.setTextSize(15);
            textTv.setTextColor(Ui.attrColor(c, R.attr.tlText));
            textTv.setLineSpacing(Ui.dp(c, 2), 1f);
            LinearLayout.LayoutParams lpText = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            lpText.leftMargin = Ui.dp(c, 8);
            textTv.setLayoutParams(lpText);
            addView(textTv);

            setBackground(Ui.press(Ui.bgStroke(c, Ui.attrColor(c, R.attr.tlSurface),
                    Ui.attrColor(c, R.attr.tlStroke), Ui.dp(c, 12))));
            setState(STATE_NORMAL);
            setOnClickListener(v -> onOptionClick());
        }

        private void onOptionClick() {
            Question q = getQ(ids[cur]);
            if (mode == MODE_RECITE || answeredSet.contains(q.id)) return;
            int type = q.type;
            if (type == QuestionType.SORT) {
                onSortClick(this);
                return;
            }
            if (type == QuestionType.MULTI) {
                selected = !selected;
                setState(selected ? STATE_SELECTED : STATE_NORMAL);
                btnMultiConfirm.setVisibility(optionsBox.getChildCount() > 0 ? View.VISIBLE : View.GONE);
                return;
            }
            // 单选 / 判断
            for (int i = 0; i < optionsBox.getChildCount(); i++) {
                OptionView ov = (OptionView) optionsBox.getChildAt(i);
                ov.selected = (ov == this);
                ov.setState(ov.selected ? STATE_SELECTED : STATE_NORMAL);
            }
            answerSingle(letter);
        }

        void setState(int state) {
            int surface = Ui.attrColor(getContext(), R.attr.tlSurface);
            int stroke = Ui.attrColor(getContext(), R.attr.tlStroke);
            int letterBg = Ui.attrColor(getContext(), R.attr.tlChipBg);
            int letterFg = Ui.attrColor(getContext(), R.attr.tlTextSub);
            switch (state) {
                case STATE_SELECTED:
                    surface = Ui.attrColor(getContext(), R.attr.tlPrimaryBg);
                    stroke = Ui.attrColor(getContext(), R.attr.tlPrimary);
                    letterBg = Ui.attrColor(getContext(), R.attr.tlPrimary);
                    letterFg = Ui.attrColor(getContext(), R.attr.tlOnPrimary);
                    break;
                case STATE_CORRECT:
                    surface = Ui.attrColor(getContext(), R.attr.tlGreenBg);
                    stroke = Ui.attrColor(getContext(), R.attr.tlGreen);
                    letterBg = Ui.attrColor(getContext(), R.attr.tlGreen);
                    letterFg = Ui.attrColor(getContext(), R.attr.tlOnPrimary);
                    break;
                case STATE_WRONG:
                    surface = Ui.attrColor(getContext(), R.attr.tlRedBg);
                    stroke = Ui.attrColor(getContext(), R.attr.tlRed);
                    letterBg = Ui.attrColor(getContext(), R.attr.tlRed);
                    letterFg = Ui.attrColor(getContext(), R.attr.tlOnPrimary);
                    break;
                case STATE_DIM:
                    stroke = Ui.attrColor(getContext(), R.attr.tlStroke);
                    break;
                default:
                    break;
            }
            setBackground(Ui.press(Ui.bgStroke(getContext(), surface, stroke, Ui.dp(getContext(), 12))));
            letterTv.setBackground(Ui.bg(letterBg, Ui.dp(getContext(), 17)));
            letterTv.setTextColor(letterFg);
            // 排序题：已排项显示点击顺序号，未排显示字母
            letterTv.setText(sortNo > 0 ? String.valueOf(sortNo) : String.valueOf(letter));
        }
    }
}