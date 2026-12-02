/*
 * 题练星（TiLianXing）— 完全离线的本地题库刷题应用
 * 源码说明、题库格式与构建方式见仓库根目录 README.md
 */

package com.tilianxing.quiz.ui;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Spinner;
import android.widget.TextView;

import com.tilianxing.quiz.R;
import com.tilianxing.quiz.core.QuestionType;
import com.tilianxing.quiz.data.Db;
import com.tilianxing.quiz.data.Question;
import com.tilianxing.quiz.util.ShareUtil;
import com.tilianxing.quiz.util.Ui;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 题目列表：全部浏览 / 错题本 / 收藏 / 疑错标记 / 搜索 共用 */
public class QuestionListActivity extends BaseActivity {

    public static final int SCOPE_ALL = 0;
    public static final int SCOPE_WRONG = 1;
    public static final int SCOPE_FAV = 2;
    public static final int SCOPE_FLAGGED = 3;

    public static final int FILTER_ALL = -1;
    public static final int FILTER_UNRESOLVED = 0;
    public static final int FILTER_RESOLVED = 1;

    private long bankId;
    private int scope;
    private int filter;
    private String titleText = "";

    private ListView list;
    private TextView countTv, actionBtn;
    private View emptyView;
    private EditText search;
    private Spinner catSpinner;
    private View catRow;
    private List<String> categories = new ArrayList<>();
    private String category = null;
    private int typeMask = -1;
    private String query = "";
    /** 「全部题目」列表按查答案展示：不显示作答状态，直接给选项和答案（有无关键词都一样） */
    private boolean answerMode = false;
    /** 是否跨题库搜索（从题库内进入时可切换） */
    private boolean acrossBanks = false;
    private TextView scopeThis, scopeAll;
    private List<Long> ids = new ArrayList<>();
    private QuestionAdapter adapter;
    private Map<Long, String> bankNames = new HashMap<>();

    public static void start(Context c, long bankId, int scope, int filter, String title) {
        Intent it = new Intent(c, QuestionListActivity.class);
        it.putExtra("bank", bankId);
        it.putExtra("scope", scope);
        it.putExtra("filter", filter);
        it.putExtra("title", title == null ? "" : title);
        c.startActivity(it);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_question_list);

        bankId = getIntent().getLongExtra("bank", 0);
        scope = getIntent().getIntExtra("scope", SCOPE_ALL);
        answerMode = scope == SCOPE_ALL;
        filter = getIntent().getIntExtra("filter", FILTER_ALL);
        titleText = getIntent().getStringExtra("title");
        if (titleText == null) titleText = "";

        ((TextView) findViewById(R.id.title)).setText(titleText);
        countTv = findViewById(R.id.countTv);
        list = findViewById(R.id.list);
        emptyView = findViewById(R.id.emptyView);
        search = findViewById(R.id.search);
        actionBtn = findViewById(R.id.actionBtn);
        catRow = findViewById(R.id.catRow);
        catSpinner = findViewById(R.id.catSpinner);

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());

        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                query = s.toString();
                load();
            }
        });

        buildChips();
        buildCategoryRow();
        setupSearchBox();
        setupScopeRow();
        load();
    }

    /** 搜索框右侧的「粘贴」「清空」：粘贴读系统剪贴板，清空只清关键词 */
    private void setupSearchBox() {
        findViewById(R.id.btnPaste).setOnClickListener(v -> {
            android.content.ClipboardManager cm =
                    (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) {
                Ui.toast(this, "剪贴板是空的");
                return;
            }
            android.content.ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) {
                Ui.toast(this, "剪贴板是空的");
                return;
            }
            CharSequence text = clip.getItemAt(0).coerceToText(this);
            String s = text == null ? "" : text.toString().trim().replace('\n', ' ');
            if (s.isEmpty()) {
                Ui.toast(this, "剪贴板是空的");
                return;
            }
            search.setText(s);
            search.setSelection(s.length());
        });
        findViewById(R.id.btnClearQuery).setOnClickListener(v -> {
            search.setText("");
            query = "";
            load();
        });
    }

    /**
     * 搜索范围：题库内进入时可切「当前题库 / 全题库」；
     * 从首页（错题本、收藏夹）进入本身就没有题库概念，隐藏这行。
     */
    private void setupScopeRow() {
        View row = findViewById(R.id.scopeRow);
        scopeThis = findViewById(R.id.scopeThis);
        scopeAll = findViewById(R.id.scopeAll);
        if (scopeBank() <= 0) {
            row.setVisibility(View.GONE);
            return;
        }
        row.setVisibility(View.VISIBLE);
        scopeThis.setOnClickListener(v -> {
            acrossBanks = false;
            category = null;
            styleScope();
            buildCategoryRow();
            load();
        });
        scopeAll.setOnClickListener(v -> {
            acrossBanks = true;
            category = null;
            // 跨题库时分类没有统一口径，收起来避免误解
            catRow.setVisibility(View.GONE);
            styleScope();
            load();
        });
        styleScope();
    }

    /** 选中态用主题色实底 + 白字（浅色底在深色模式下几乎看不出选中，点选后没有反馈感） */
    private void styleScope() {
        int activeBg = Ui.attrColor(this, R.attr.tlPrimary);
        int idleBg = Ui.attrColor(this, R.attr.tlChipBg);
        int activeFg = Ui.attrColor(this, R.attr.tlOnPrimary);
        int idleFg = Ui.attrColor(this, R.attr.tlTextSub);
        scopeThis.setTextColor(acrossBanks ? idleFg : activeFg);
        scopeAll.setTextColor(acrossBanks ? activeFg : idleFg);
        scopeThis.setBackground(Ui.bg(acrossBanks ? idleBg : activeBg, Ui.dp(this, 14)));
        scopeAll.setBackground(Ui.bg(acrossBanks ? activeBg : idleBg, Ui.dp(this, 14)));
    }

    /** 当前生效的题库 ID：0 表示跨题库 */
    private long scopeBank() {
        return acrossBanks ? 0 : bankId;
    }

    private void buildChips() {
        List<TextView> chips = new ArrayList<>();
        chips.add(Ui.chip(this, "全部", R.attr.tlPrimary, R.attr.tlPrimaryBg));
        for (int i = 0; i < QuestionType.COUNT; i++) {
            chips.add(Ui.chip(this, QuestionType.SHORT_NAMES[i], R.attr.tlTextSub, R.attr.tlChipBg));
        }
        // 全部题型 + 题型 chips
        LinearLayout box = findViewById(R.id.chips);
        box.removeAllViews();
        for (int i = 0; i < chips.size(); i++) {
            TextView t = chips.get(i);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = Ui.dp(this, 6);
            t.setLayoutParams(lp);
            final int type = i - 1;
            final int idx = i;
            t.setOnClickListener(v -> {
                // 掩码语义：bit0=单选…bit6=看图，-1 表示不限（原来直接把题型序号当掩码，导致选单选查不到题、选简答却出判断题）
                typeMask = type < 0 ? -1 : (1 << type);
                refreshChipStyle(box, idx);
                load();
            });
            box.addView(t);
        }
        // 错题本特有：未掌握/已掌握
        if (scope == SCOPE_WRONG) {
            TextView all = Ui.chip(this, "全部状态", R.attr.tlTextSub, R.attr.tlChipBg);
            TextView un = Ui.chip(this, "未掌握", R.attr.tlTextSub, R.attr.tlChipBg);
            TextView re = Ui.chip(this, "已掌握", R.attr.tlTextSub, R.attr.tlChipBg);
            all.setId(901);
            un.setId(902);
            re.setId(903);
            all.setOnClickListener(v -> {
                filter = FILTER_ALL;
                load();
            });
            un.setOnClickListener(v -> {
                filter = FILTER_UNRESOLVED;
                load();
            });
            re.setOnClickListener(v -> {
                filter = FILTER_RESOLVED;
                load();
            });
            box.addView(all);
            box.addView(un);
            box.addView(re);
        }
        refreshChipStyle(box, 0);
    }

    private void refreshChipStyle(LinearLayout box, int activeIndex) {
        for (int i = 0; i < box.getChildCount(); i++) {
            TextView t = (TextView) box.getChildAt(i);
            t.setTextColor(Ui.attrColor(this, i == activeIndex ? R.attr.tlPrimary : R.attr.tlTextSub));
            t.setBackground(Ui.bg(Ui.attrColor(this, i == activeIndex ? R.attr.tlPrimaryBg : R.attr.tlChipBg),
                    Ui.dp(this, 14)));
        }
    }

    private void buildCategoryRow() {
        if (scopeBank() <= 0) {
            catRow.setVisibility(View.GONE);
            return;
        }
        categories = Db.categories(bankId);
        if (categories.isEmpty()) {
            catRow.setVisibility(View.GONE);
            return;
        }
        catRow.setVisibility(View.VISIBLE);
        List<String> items = new ArrayList<>();
        items.add("全部分类");
        items.addAll(categories);
        ArrayAdapter<String> aa = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, items);
        aa.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        catSpinner.setAdapter(aa);
        catSpinner.setOnItemSelectedListener(new Spinner.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> p, View v, int pos, long id) {
                category = pos == 0 ? null : items.get(pos);
                load();
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> p) {
            }
        });
    }

    private void load() {
        int wrongFilter;
        boolean favOnly;
        boolean flaggedOnly;
        switch (scope) {
            case SCOPE_WRONG:
                wrongFilter = filter;
                favOnly = false;
                flaggedOnly = false;
                break;
            case SCOPE_FAV:
                wrongFilter = -1;
                favOnly = true;
                flaggedOnly = false;
                break;
            case SCOPE_FLAGGED:
                wrongFilter = -1;
                favOnly = false;
                flaggedOnly = true;
                break;
            default:
                wrongFilter = -1;
                favOnly = false;
                flaggedOnly = false;
                break;
        }
        ids = Db.listIds(scopeBank(), typeMask, category, wrongFilter, favOnly, flaggedOnly, query);
        adapter = new QuestionAdapter();
        list.setAdapter(adapter);
        countTv.setText("共 " + ids.size() + " 题");
        emptyView.setVisibility(ids.isEmpty() ? View.VISIBLE : View.GONE);
        list.setVisibility(ids.isEmpty() ? View.GONE : View.VISIBLE);

        // 快捷练习按钮
        if (scope == SCOPE_WRONG) {
            int un = Db.wrongCount(scopeBank(), 0);
            actionBtn.setText("重做未掌握 " + un + " 题");
            actionBtn.setOnClickListener(v -> {
                List<Long> wids = Db.wrongIds(scopeBank(), 0);
                PracticeActivity.startPractice(this, scopeBank(), wids, 0,
                        PracticeActivity.MODE_WRONG, "错题重练", false);
            });
        } else if (scope == SCOPE_ALL) {
            actionBtn.setText("练习全部 " + ids.size() + " 题");
            actionBtn.setOnClickListener(v -> PracticeActivity.startPractice(this, scopeBank(), ids, 0,
                    PracticeActivity.MODE_PRACTICE, titleText, false));
        } else if (scope == SCOPE_FAV) {
            actionBtn.setText("练习全部收藏");
            actionBtn.setOnClickListener(v -> PracticeActivity.startPractice(this, scopeBank(), ids, 0,
                    PracticeActivity.MODE_PRACTICE, "收藏练习", false));
        } else {
            actionBtn.setText("练习全部 " + ids.size() + " 题");
            actionBtn.setOnClickListener(v -> PracticeActivity.startPractice(this, scopeBank(), ids, 0,
                    PracticeActivity.MODE_PRACTICE, "疑错练习", false));
        }
        actionBtn.setVisibility(View.VISIBLE);

        // 收藏夹专属：背题模式浏览（答案默认隐藏，先回忆再看，复用背题显隐按钮）
        TextView btnRecite = findViewById(R.id.btnRecite);
        if (scope == SCOPE_FAV && !ids.isEmpty()) {
            btnRecite.setVisibility(View.VISIBLE);
            btnRecite.setOnClickListener(v -> {
                // 固定种子乱序（同一收藏集顺序稳定，避免顺序记忆）
                long[] arr = new long[ids.size()];
                for (int i = 0; i < arr.length; i++) arr[i] = ids.get(i);
                PracticeActivity.reciteShuffle(arr, bankId);
                List<Long> shuffled = new ArrayList<>(arr.length);
                for (long id : arr) shuffled.add(id);
                PracticeActivity.startPractice(this, scopeBank(), shuffled, 0,
                        PracticeActivity.MODE_RECITE, "收藏背题", false);
            });
        } else {
            btnRecite.setVisibility(View.GONE);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        load();
    }

    private class QuestionAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return ids.size();
        }

        @Override
        public Object getItem(int position) {
            return ids.get(position);
        }

        @Override
        public long getItemId(int position) {
            return ids.get(position);
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View v = convertView;
            if (v == null) {
                v = LayoutInflater.from(QuestionListActivity.this).inflate(R.layout.item_question_row, parent, false);
            }
            long qid = ids.get(position);
            Question q = Db.getQuestion(qid);
            if (q == null) return v;

            TextView typeChip = v.findViewById(R.id.typeChip);
            TextView statusTv = v.findViewById(R.id.statusTv);
            TextView bankTv = v.findViewById(R.id.bankTv);
            TextView content = v.findViewById(R.id.content);
            TextView badges = v.findViewById(R.id.badges);
            TextView btnShare = v.findViewById(R.id.btnShare);
            TextView optionsTv = v.findViewById(R.id.optionsTv);
            TextView answerTv = v.findViewById(R.id.answerTv);

            typeChip.setText(QuestionType.SHORT_NAMES[q.type]);
            typeChip.setBackground(Ui.bg(typeBg(q.type), Ui.dp(QuestionListActivity.this, 12)));
            typeChip.setTextColor(Ui.attrColor(QuestionListActivity.this, R.attr.tlOnPrimary));
            typeChip.setTextSize(11);

            int st = Db.lastStatus(qid);
            // 搜索 / 浏览全部题目时这是一份「查答案」的结果页，不再显示未作答 / 答对 / 答错
            boolean searching = answerMode || (query != null && !query.trim().isEmpty());
            if (searching) {
                statusTv.setVisibility(View.GONE);
                CharSequence opt = optionsSpan(q);
                optionsTv.setVisibility(opt.length() > 0 ? View.VISIBLE : View.GONE);
                optionsTv.setText(opt);
                answerTv.setVisibility(View.VISIBLE);
                answerTv.setText(answerLine(q));
                content.setMaxLines(3);
            } else {
                statusTv.setVisibility(View.VISIBLE);
                optionsTv.setVisibility(View.GONE);
                answerTv.setVisibility(View.GONE);
                content.setMaxLines(2);
                if (st == 1) {
                    statusTv.setText("✓ 已答对");
                    statusTv.setTextColor(Ui.attrColor(QuestionListActivity.this, R.attr.tlGreen));
                } else if (st == 2) {
                    statusTv.setText("✗ 答错过");
                    statusTv.setTextColor(Ui.attrColor(QuestionListActivity.this, R.attr.tlRed));
                } else {
                    statusTv.setText("未作答");
                    statusTv.setTextColor(Ui.attrColor(QuestionListActivity.this, R.attr.tlTextSub));
                }
            }

            if (scopeBank() <= 0) {
                String bn = bankNames.get(q.bankId);
                if (bn == null) {
                    bn = bankName(q.bankId);
                    bankNames.put(q.bankId, bn);
                }
                bankTv.setText(bn);
                bankTv.setVisibility(View.VISIBLE);
            } else {
                bankTv.setText("");
            }

            content.setText(highlight(com.tilianxing.quiz.util.TextUtil.rich(
                    (q.imgPaths != null && !q.imgPaths.isEmpty() ? "[图] " : "") + q.content)));
            StringBuilder b = new StringBuilder();
            if (Db.isFav(qid)) b.append("★ 收藏  ");
            if (q.flagged) b.append("⚑ 疑错");
            badges.setText(b.toString());
            badges.setVisibility(b.length() == 0 ? View.GONE : View.VISIBLE);

            v.setOnClickListener(vv -> PracticeActivity.startPractice(QuestionListActivity.this,
                    bankId, ids, position, scope == SCOPE_WRONG ? PracticeActivity.MODE_WRONG
                            : PracticeActivity.MODE_PRACTICE, titleText, false));
            // 分享本道题目：二选一（不含答案 / 含答案+解析）
            btnShare.setOnClickListener(vv -> ShareUtil.showChooser(QuestionListActivity.this,
                    q, bankName(q.bankId), position + 1, ids.size(),
                    q.options, q.answer, null, null));
            return v;
        }
    }

    /**
     * 把命中的关键词在题干里标出来。
     *
     * <p>搜的是题干 / 答案 / 解析三处，列表只展示题干，所以这里只高亮题干里的命中位置；
     * 题型标记等已有样式用 SpannableStringBuilder 原样带过去，不会被覆盖。</p>
     */
    private CharSequence highlight(CharSequence src) {
        if (query == null || query.trim().isEmpty() || src == null) return src;
        String key = query.trim().toLowerCase();
        String text = src.toString().toLowerCase();
        if (!text.contains(key)) return src;
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder(src);
        int from = 0;
        while (true) {
            int i = text.indexOf(key, from);
            if (i < 0) break;
            sb.setSpan(new android.text.style.BackgroundColorSpan(0x55FFB300), i, i + key.length(),
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            from = i + key.length();
        }
        return sb;
    }

    /**
     * 搜索结果的选项列表：每行「A. 选项」，正确项前面打 ✓ 并显示为绿色加粗，
     * 这样不用点进去也能直接对答案。
     */
    private CharSequence optionsSpan(com.tilianxing.quiz.data.Question q) {
        if (q.options == null || q.options.isEmpty()) return "";
        // 只有「选字母」的题型才逐项打勾；排序题的答案是一串排列，全勾会误导
        boolean letterAnswer = q.type == com.tilianxing.quiz.core.QuestionType.SINGLE
                || q.type == com.tilianxing.quiz.core.QuestionType.MULTI
                || q.type == com.tilianxing.quiz.core.QuestionType.JUDGE;
        String answerLetters = letterAnswer
                ? com.tilianxing.quiz.core.AnswerUtil.extractLetters(q.answer) : "";
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder();
        int green = Ui.attrColor(this, R.attr.tlGreen);
        for (int i = 0; i < q.options.size(); i++) {
            char letter = (char) ('A' + i);
            boolean right = letterAnswer && answerLetters.indexOf(letter) >= 0;
            int start = sb.length();
            sb.append(right ? "✓ " : "    ").append(letter).append(". ").append(q.options.get(i));
            if (right) {
                sb.setSpan(new android.text.style.ForegroundColorSpan(green), start, sb.length(),
                        android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), start,
                        sb.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (i < q.options.size() - 1) sb.append("\n");
        }
        return sb;
    }

    /** 搜索结果的「正确答案」一行：选择题补上选项正文，判断题显示正确/错误 */
    private String answerLine(com.tilianxing.quiz.data.Question q) {
        String ans = q.answer == null ? "" : q.answer.trim();
        if (q.type == com.tilianxing.quiz.core.QuestionType.JUDGE) {
            return "正确答案：" + com.tilianxing.quiz.core.AnswerUtil.answerDisplay(q.type, ans);
        }
        if (q.type == com.tilianxing.quiz.core.QuestionType.SORT) {
            // 排序题的字母顺序本身有意义，不能像选择题那样去重排序（ABC 会把 CBA 显示成 ABC）
            StringBuilder order = new StringBuilder();
            String up = ans.toUpperCase();
            for (int i = 0; i < up.length(); i++) {
                char c = up.charAt(i);
                if (c >= 'A' && c <= 'F' && order.indexOf(String.valueOf(c)) < 0) order.append(c);
            }
            if (order.length() == 0) return "正确顺序：" + (ans.isEmpty() ? "（无）" : ans);
            StringBuilder sb = new StringBuilder("正确顺序：");
            for (int i = 0; i < order.length(); i++) {
                if (i > 0) sb.append(" → ");
                sb.append(order.charAt(i));
            }
            return sb.toString();
        }
        String letters = com.tilianxing.quiz.core.AnswerUtil.extractLetters(ans);
        if (letters.isEmpty() || q.options == null || q.options.isEmpty()) {
            return "参考答案：" + (ans.isEmpty() ? "（无）" : ans);
        }
        StringBuilder sb = new StringBuilder("正确答案：");
        for (int i = 0; i < letters.length(); i++) {
            char letter = letters.charAt(i);
            int idx = letter - 'A';
            if (i > 0) sb.append("  ");
            sb.append(letter).append(". ");
            sb.append(idx >= 0 && idx < q.options.size() ? q.options.get(idx) : "");
        }
        return sb.toString();
    }

    private String bankName(long bankId) {        for (com.tilianxing.quiz.data.Bank b : Db.listBanks()) {
            if (b.id == bankId) return b.name;
        }
        return "题库";
    }

    private int typeBg(int type) {
        switch (type) {
            case QuestionType.MULTI:
                return Ui.attrColor(this, R.attr.tlOrange);
            case QuestionType.JUDGE:
                return Ui.attrColor(this, R.attr.tlGreen);
            case QuestionType.FILL:
                return Ui.attrColor(this, R.attr.tlRed);
            case QuestionType.SHORT:
                return Ui.attrColor(this, R.attr.tlTextSub);
            case QuestionType.SORT:
                return Ui.attrColor(this, R.attr.tlPrimary);
            case QuestionType.LOOK:
                return Ui.attrColor(this, R.attr.tlOrange);
            default:
                return Ui.attrColor(this, R.attr.tlPrimary);
        }
    }
}
