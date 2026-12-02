/*
 * 题练星（TiLianXing）— 完全离线的本地题库刷题应用
 * 源码说明、题库格式与构建方式见仓库根目录 README.md
 */

package com.tilianxing.quiz.ui;

import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.tilianxing.quiz.R;
import com.tilianxing.quiz.core.QuestionType;
import com.tilianxing.quiz.data.Bank;
import com.tilianxing.quiz.data.Db;
import com.tilianxing.quiz.data.Prefs;
import com.tilianxing.quiz.ui.dialog.ConfirmDialog;
import com.tilianxing.quiz.ui.dialog.InputDialog;
import com.tilianxing.quiz.ui.dialog.TypeFilterDialog;
import com.tilianxing.quiz.util.Ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 题库主页：统计 + 练习模式入口 */
public class BankHomeActivity extends BaseActivity {

    private static final String EXTRA_BANK = "bank_id";
    private static final int REQ_EXPORT = 71;

    private long bankId;
    private long exportBankId;
    private TextView title, statLine, typeLine;
    private ProgressBar progress;
    private LinearLayout typeChips;
    private GridLayout grid;

    public static void start(Context c, long bankId) {
        Intent it = new Intent(c, BankHomeActivity.class);
        it.putExtra(EXTRA_BANK, bankId);
        c.startActivity(it);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_bank_home);

        bankId = getIntent().getLongExtra(EXTRA_BANK, 0);
        title = findViewById(R.id.title);
        statLine = findViewById(R.id.statLine);
        typeLine = findViewById(R.id.typeLine);
        progress = findViewById(R.id.progress);
        typeChips = findViewById(R.id.typeChips);
        grid = findViewById(R.id.grid);

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        findViewById(R.id.btnMore).setOnClickListener(v -> showMenu());

        refresh();
        buildGrid();
    }

    /** 从练习/列表/收藏页返回时实时刷新统计与入口数字 */
    @Override
    protected void onResume() {
        super.onResume();
        refresh();
        buildGrid();
    }

    private void refresh() {
        int[] types = Db.typeCounts(bankId);
        int total = 0;
        for (int t : types) total += t;
        int done = 0;
        for (Bank b : Db.listBanks()) {
            if (b.id == bankId) {
                done = b.doneCount;
            }
        }
        title.setText(bankName());
        statLine.setText(String.format(Locale.CHINA, "共 %d 题 · 已做 %d · 正确率 %d%%",
                total, done, accuracy()));
        typeLine.setText(typeSummary(types));
        progress.setProgress(total <= 0 ? 0 : Math.round(done * 100f / total));

        typeChips.removeAllViews();
        for (int i = 0; i < QuestionType.COUNT; i++) {            if (types[i] <= 0) continue;
            TextView chip = Ui.chip(this, QuestionType.SHORT_NAMES[i] + " " + types[i],
                    R.attr.tlPrimary, R.attr.tlPrimaryBg);
            int t = i;
            chip.setOnClickListener(v -> {
                List<Long> ids = Db.questionIdsByFilter(bankId, 1 << t, null, false);
                PracticeActivity.startPractice(this, bankId, ids, 0,
                        PracticeActivity.MODE_PRACTICE, QuestionType.SHORT_NAMES[t] + "练习", false);
            });
            LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            chipLp.rightMargin = Ui.dp(this, 6);
            chip.setLayoutParams(chipLp);
            typeChips.addView(chip);
        }
    }

    private String typeSummary(int[] types) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < QuestionType.COUNT; i++) {
            if (types[i] > 0) {
                if (sb.length() > 0) sb.append("  ·  ");
                sb.append(QuestionType.SHORT_NAMES[i]).append(types[i]);
            }
        }
        return sb.toString();
    }

    /**
     * 右上角 ⋮：低频与危险操作集中在这里。
     * 之前「导出试卷 / 导出题库 / 考试记录 / 重置进度」都占着宫格，一屏 12 个入口太重，
     * 现在只把真正每次进来都用得上的留在宫格里。
     */
    private void showMenu() {
        PopupMenu pm = new PopupMenu(this, findViewById(R.id.btnMore));
        pm.getMenu().add("考试记录");
        pm.getMenu().add("标记疑错（问题题目）");
        pm.getMenu().add("导出试卷（Word）");
        pm.getMenu().add("导出题库（Excel）");
        pm.getMenu().add("重置练习进度");
        pm.getMenu().add("重命名题库");
        pm.getMenu().add("删除题库");
        pm.setOnMenuItemClickListener(item -> {
            switch (item.getTitle().toString()) {
                case "考试记录":
                    startActivity(new Intent(this, StatsActivity.class));
                    return true;
                case "标记疑错（问题题目）":
                    QuestionListActivity.start(this, bankId, QuestionListActivity.SCOPE_FLAGGED,
                            QuestionListActivity.FILTER_ALL, "标记疑错");
                    return true;
                case "导出试卷（Word）":
                    ExportExamActivity.start(this, bankId);
                    return true;
                case "导出题库（Excel）":
                    export();
                    return true;
                case "重置练习进度":
                    confirmResetPractice();
                    return true;
                case "重命名题库":
                    InputDialog.show(this, "重命名题库", title.getText().toString(), "题库名称", name -> {
                        if (!name.isEmpty()) {
                            Db.renameBank(bankId, name);
                            title.setText(name);
                        }
                    });
                    return true;
                case "删除题库":
                    ConfirmDialog.showDanger(this, "删除题库",
                            "将删除该题库及其全部题目、记录，此操作不可恢复。确定删除？",
                            () -> {
                                Db.deleteBank(bankId);
                                finish();
                            });
                    return true;
            }
            return false;
        });
        pm.show();
    }

    private String bankName() {
        for (Bank b : Db.listBanks()) {
            if (b.id == bankId) return b.name;
        }
        return "题库";
    }

    private int accuracy() {
        for (Bank b : Db.listBanks()) {
            if (b.id == bankId) return b.accuracy();
        }
        return 0;
    }

    private void export() {
        exportBankId = bankId;
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        intent.putExtra(Intent.EXTRA_TITLE, title.getText().toString() + ".xlsx");
        startActivityForResult(intent, REQ_EXPORT);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_EXPORT && resultCode == RESULT_OK && data != null && data.getData() != null) {
            try {
                java.io.OutputStream os = getContentResolver().openOutputStream(data.getData());
                if (os != null) {
                    com.tilianxing.quiz.core.XlsxWriter.write(os, "题库", Db.exportRows(exportBankId));
                    os.close();
                    Ui.toast(this, "已导出题库 Excel");
                }
            } catch (Exception e) {
                Ui.toast(this, "导出失败：" + e.getMessage());
            }
        }
    }

    private void buildGrid() {
        grid.removeAllViews();
        addItem("顺序练习", "继续或重新开始", () -> {
            List<Long> ids = Db.questionIds(bankId);
            if (ids.isEmpty()) {
                Ui.toast(this, "题库为空");
                return;
            }
            startWithChoice("顺序练习", PracticeActivity.MODE_PRACTICE, ids, "练到");
        });
        addItem("随机刷题", "随机打乱题目", () -> {
            List<Long> ids = Db.questionIdsByFilter(bankId, -1, null, true);
            if (ids.isEmpty()) {
                Ui.toast(this, "题库为空");
                return;
            }
            PracticeActivity.startPractice(this, bankId, ids, 0,
                    PracticeActivity.MODE_PRACTICE, "随机刷题", false);
        });
        addItem("背题模式", "看题回忆，乱序防记序", () -> {
            List<Long> ids = Db.questionIds(bankId);
            if (ids.isEmpty()) {
                Ui.toast(this, "题库为空");
                return;
            }
            // 固定种子乱序：同一题库每次顺序相同（续看位置有效），且避免顺序记忆
            long[] arr = new long[ids.size()];
            for (int i = 0; i < arr.length; i++) arr[i] = ids.get(i);
            PracticeActivity.reciteShuffle(arr, bankId);
            List<Long> shuffled = new ArrayList<>(arr.length);
            for (long id : arr) shuffled.add(id);
            startWithChoice("背题模式", PracticeActivity.MODE_RECITE, shuffled, "看到");
        });
        addItem("专项练习", "按题型/分类筛选", () ->
                TypeFilterDialog.show(this, bankId, (mask, category, random) -> {
                    List<Long> ids = Db.questionIdsByFilter(bankId, mask, category, random);
                    if (ids.isEmpty()) {
                        Ui.toast(this, "该组合下没有题目");
                        return;
                    }
                    PracticeActivity.startPractice(this, bankId, ids, 0,
                            PracticeActivity.MODE_PRACTICE, "专项练习", false, true);
                }));
        addItem("浏览全部题目", "列表 + 搜索", () ->
                QuestionListActivity.start(this, bankId, QuestionListActivity.SCOPE_ALL,
                        QuestionListActivity.FILTER_ALL, "全部题目"));
        addItem("模拟考试", "计时 + 评分", () ->
                startActivity(new Intent(this, ExamConfigActivity.class)
                        .putExtra(ExamConfigActivity.EXTRA_BANK, bankId)));
        addItem("错题重做", Db.wrongCount(bankId, 0) + " 道未掌握", () ->
                QuestionListActivity.start(this, bankId, QuestionListActivity.SCOPE_WRONG,
                        QuestionListActivity.FILTER_UNRESOLVED, "错题重做"));
        addItem("收藏练习", Db.favCount(bankId) + " 道", () ->
                QuestionListActivity.start(this, bankId, QuestionListActivity.SCOPE_FAV,
                        QuestionListActivity.FILTER_ALL, "收藏练习"));
    }

    /** 重置练习进度：清空该题库的作答记录与错题，题目和收藏不动 */
    private void confirmResetPractice() {
        ConfirmDialog.show(this, "重置练习进度",
                "将清除本题库的全部作答记录（已做、正确率、错题归零），顺序练习回到第 1 题。题库题目与收藏不受影响，确定？", () -> {
                    Db.resetBankPractice(bankId);
                    Ui.toast(this, "已重置，顺序练习回到第 1 题");
                    refresh();
                    buildGrid();
                });
    }

    /** 顺序练习 / 背题模式：有进度时让用户选「从上次继续」或「重新开始」 */
    private void startWithChoice(String title, int mode, List<Long> ids, String verb) {
        int lastIdx = -1;
        long lastQid = Db.getProgress(bankId);
        if (lastQid > 0) lastIdx = ids.indexOf(lastQid);
        if (lastIdx <= 0) {
            // 无进度或上次就在第一题：直接从头开始
            PracticeActivity.startPractice(this, bankId, ids, 0, mode, title, true, true);
            return;
        }
        final List<Long> fIds = ids;
        final int fLast = lastIdx;
        final int fMode = mode;
        // 顺序练习里选「从头开始」同时清空作答记录，否则用户会觉得「点了从第 1 题开始却没有重置进度」
        final boolean resetOnRestart = mode == PracticeActivity.MODE_PRACTICE;
        new android.app.AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage("上次" + verb + "第 " + (fLast + 1) + " 题（共 " + ids.size() + " 题），从哪里开始？"
                        + (resetOnRestart ? "\n\n选「从头开始」会同时清空本题库的作答记录与错题（题目、收藏不受影响）。" : ""))
                .setPositiveButton("从上次继续（第 " + (fLast + 1) + " 题）", (d, w) ->
                        PracticeActivity.startPractice(this, bankId, fIds, fLast, fMode, title, true, true))
                .setNegativeButton(resetOnRestart ? "从头开始（清空记录，第 1 题）" : "从头开始（第 1 题）", (d, w) -> {
                    if (resetOnRestart) Db.resetBankPractice(bankId);
                    PracticeActivity.startPractice(this, bankId, fIds, 0, fMode, title, true, true);
                })
                .setNeutralButton("取消", null)
                .show();
    }

    private void addItem(String label, String sub, Runnable action) {
        LinearLayout card = Ui.card(this);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
        TextView t = Ui.text(this, label, 15, R.attr.tlText, Typeface.BOLD);
        TextView s = Ui.text(this, sub, 12, R.attr.tlTextSub, 0);
        card.addView(t);
        card.addView(s, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        s.setPadding(0, Ui.dp(this, 2), 0, 0);
        card.setOnClickListener(v -> action.run());
        grid.addView(card, new GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED, 1f),
                GridLayout.spec(GridLayout.UNDEFINED, 1f)));
        ((GridLayout.LayoutParams) card.getLayoutParams()).setMargins(
                Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
    }
}