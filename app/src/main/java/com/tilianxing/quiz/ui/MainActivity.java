/*
 * 题练星（TiLianXing）— 完全离线的本地题库刷题应用
 * 源码说明、题库格式与构建方式见仓库根目录 README.md
 */

package com.tilianxing.quiz.ui;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.tilianxing.quiz.R;
import com.tilianxing.quiz.core.QuestionType;
import com.tilianxing.quiz.core.XlsxWriter;
import com.tilianxing.quiz.data.Bank;
import com.tilianxing.quiz.data.Db;
import com.tilianxing.quiz.data.DemoBank;
import com.tilianxing.quiz.data.Prefs;
import com.tilianxing.quiz.ui.dialog.ConfirmDialog;
import com.tilianxing.quiz.ui.dialog.InputDialog;
import com.tilianxing.quiz.util.Ui;

import java.io.FileNotFoundException;
import java.io.OutputStream;
import java.util.List;
import java.util.Map;

/** 首页：题库管理 + 全局入口 */
public class MainActivity extends BaseActivity {

    private static final int REQ_EXPORT = 101;
    private static final int REQ_IMPORT_FILE = 102;

    private long exportBankId = 0;

    private ListView list;
    private View emptyView;
    private TextView btnGenerate, btnImport, btnSettings;
    private TextView quickWrong, quickFav, quickStats;
    private BankAdapter adapter;
    private Map<Long, int[]> typeCounts;
    /** 每个题库的断点下标（0 起），避免每次绘制列表都重新查一遍题目 id */
    private final Map<Long, Integer> resumeIndexes = new java.util.HashMap<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        list = findViewById(R.id.list);
        emptyView = findViewById(R.id.emptyView);
        btnGenerate = findViewById(R.id.btnGenerate);
        btnImport = findViewById(R.id.btnImport);
        btnSettings = findViewById(R.id.btnSettings);
        quickWrong = findViewById(R.id.quickWrong);
        quickFav = findViewById(R.id.quickFav);
        quickStats = findViewById(R.id.quickStats);

        btnSettings.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        btnImport.setOnClickListener(v -> showImportSource());
        btnGenerate.setOnClickListener(v -> generateDemo());
        // 空态里的引导按钮与顶部「生成示例题库」是同一个动作
        findViewById(R.id.btnEmptyDemo).setOnClickListener(v -> generateDemo());

        quickWrong.setOnClickListener(v -> QuestionListActivity.start(this, 0, QuestionListActivity.SCOPE_WRONG,
                QuestionListActivity.FILTER_ALL, "错题本"));
        quickFav.setOnClickListener(v -> QuestionListActivity.start(this, 0, QuestionListActivity.SCOPE_FAV,
                QuestionListActivity.FILTER_ALL, "收藏夹"));
        quickStats.setOnClickListener(v -> startActivity(new Intent(this, StatsActivity.class)));
    }

    /**
     * 「导入题库」第一步：先选来源。
     *
     * <p>选本地文件直接拉起系统文件选择器，选完才进导入页（带文件预览）；
     * 选链接直接弹输入框，填完进导入页下载。中间不再有「尚未选择文件」的空页面。</p>
     */
    private void showImportSource() {
        new android.app.AlertDialog.Builder(this)
                .setTitle("导入题库")
                .setItems(new String[]{"从本地文件导入", "从链接导入（URL）"}, (d, which) -> {
                    if (which == 0) {
                        pickImportFile();
                    } else {
                        InputDialog.show(this, "从链接导入题库", Prefs.lastImportUrl(),
                                "https://example.com/tiku.json", url -> {
                                    if (url != null && !url.trim().isEmpty()) {
                                        ImportActivity.startWithUrl(this, url.trim());
                                    }
                                });
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 本地文件：用系统文件选择器挑一个题库文件，选完直接进导入页 */
    private void pickImportFile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "application/json",
                "text/json",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                "text/plain",
                "text/csv",
                "application/octet-stream"});
        try {
            startActivityForResult(intent, REQ_IMPORT_FILE);
        } catch (Exception e) {
            Ui.toast(this, "无法打开文件选择器");
        }
    }

    private void generateDemo() {        ConfirmDialog.show(this, "生成示例题库",
                "将生成「网络技术培训示例」题库（34 题：单选/多选/判断/填空/简答，覆盖网络基础、光纤接入、专线产品、网络检测等分类），用于体验功能与参考导入格式。",
                () -> {
                    long bankId = Db.createBank("网络技术培训示例", "内置示例");
                    Db.importQuestions(bankId, DemoBank.build());
                    Ui.toast(MainActivity.this, "已生成示例题库");
                    refresh();
                });
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        // 首页只保留题库列表；答题统计统一放在「练习统计」页，避免首屏堆数字
        resumeIndexes.clear();
        typeCounts = Db.typeCountsMap();
        adapter = new BankAdapter(Db.listBanks());
        list.setAdapter(adapter);
        emptyView.setVisibility(adapter.getCount() == 0 ? View.VISIBLE : View.GONE);
        list.setVisibility(adapter.getCount() == 0 ? View.GONE : View.VISIBLE);
    }

    /**
     * 顺序练习的断点下标（0 起）。
     *
     * <p>存的是「最后答过的题」，但「继续」应该接着做下一道，所以这里 +1 指向第一道还没做的题；
     * 已经做到最后一题时不再前移。0 表示没有断点（按钮不显示）。</p>
     */
    private int resumeIndex(Bank b) {
        Integer cached = resumeIndexes.get(b.id);
        if (cached != null) return cached;
        int idx = 0;
        long lastQid = Db.getProgress(b.id);
        if (lastQid > 0) {
            List<Long> ids = Db.questionIds(b.id);
            int last = ids.indexOf(lastQid);
            if (last >= 0) {
                idx = last + 1 < ids.size() ? last + 1 : last;
            }
        }
        resumeIndexes.put(b.id, idx);
        return idx;
    }

    /** 题库行操作：重命名 / 导出 / 删除 */
    private void showBankMenu(Bank bank) {
        PopupMenu pm = new PopupMenu(this, list);
        pm.getMenu().add("重命名");
        pm.getMenu().add("导出为 Excel");
        pm.getMenu().add("删除题库");
        pm.setOnMenuItemClickListener(item -> {
            String s = item.getTitle().toString();
            if ("重命名".equals(s)) {
                InputDialog.show(this, "重命名题库", bank.name, "题库名称",
                        name -> {
                            if (!name.isEmpty()) {
                                Db.renameBank(bank.id, name);
                                refresh();
                            }
                        });
            } else if ("导出 Excel".equals(s)) {
                exportBank(bank);
            } else if ("删除题库".equals(s)) {
                ConfirmDialog.showDanger(this, "删除题库",
                        "将删除题库「" + bank.name + "」及其全部题目、错题、记录，此操作不可恢复。确定删除？",
                        () -> {
                            Db.deleteBank(bank.id);
                            refresh();
                        });
            }
            return true;
        });
        pm.show();
    }

    private void exportBank(Bank bank) {
        exportBankId = bank.id;
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        intent.putExtra(Intent.EXTRA_TITLE, bank.name + ".xlsx");
        startActivityForResult(intent, REQ_EXPORT);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_IMPORT_FILE) {
            if (resultCode == Activity.RESULT_OK && data != null && data.getData() != null) {
                ImportActivity.startWithUri(this, data.getData());
            }
            return;
        }
        if (requestCode == REQ_EXPORT && resultCode == Activity.RESULT_OK && data != null) {
            Uri uri = data.getData();
            if (uri == null) return;
            try {
                OutputStream out = getContentResolver().openOutputStream(uri);
                if (out != null) {
                    XlsxWriter.write(out, "题库", Db.exportRows(exportBankId));
                    out.close();
                    exportBankId = 0;
                    Ui.toast(this, "已导出题库 Excel");
                }
            } catch (Exception e) {
                Ui.toast(this, "导出失败：" + e.getMessage());
            }
        }
    }

    private class BankAdapter extends BaseAdapter {
        private final List<Bank> banks = Db.listBanks();

        BankAdapter(List<Bank> banks) {
            this.banks.clear();
            this.banks.addAll(banks);
        }

        @Override
        public int getCount() {
            return banks.size();
        }

        @Override
        public Object getItem(int position) {
            return banks.get(position);
        }

        @Override
        public long getItemId(int position) {
            return banks.get(position).id;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View v = convertView;
            if (v == null) {
                v = LayoutInflater.from(MainActivity.this).inflate(R.layout.item_bank, parent, false);
            }
            Bank b = banks.get(position);
            TextView name = v.findViewById(R.id.name);
            TextView counts = v.findViewById(R.id.counts);
            TextView lastAt = v.findViewById(R.id.lastAt);
            ProgressBar progress = v.findViewById(R.id.progress);
            TextView btnContinue = v.findViewById(R.id.btnContinue);

            name.setText(b.name);
            int[] tc = typeCounts == null ? null : typeCounts.get(b.id);
            StringBuilder sb = new StringBuilder("共 ").append(b.questionCount).append(" 题");
            if (tc != null) {
                boolean first = true;
                for (int i = 0; i < QuestionType.COUNT; i++) {
                    if (tc[i] > 0) {
                        if (first) {
                            sb.append("  ·  ");
                            first = false;
                        } else {
                            sb.append("  ");
                        }
                        sb.append(QuestionType.SHORT_NAMES[i]).append(tc[i]);
                    }
                }
            }
            sb.append("  ·  已做 ").append(b.doneCount)
                    .append("  ·  正确率 ").append(b.accuracy()).append("%");
            counts.setText(sb.toString());
            lastAt.setText(b.lastAt > 0 ? "最近 " + Ui.fmtTime(b.lastAt) : "");
            progress.setProgress(Math.round(b.progress() * 100));

            v.setOnClickListener(vv -> BankHomeActivity.start(MainActivity.this, b.id));
            v.setOnLongClickListener(vv -> {
                showBankMenu(b);
                return true;
            });

            // 断点续做：做过题才显示；全部做完改成「重刷一遍」，避免出现「已做 0 · 继续第 2 题」这种矛盾
            if (b.doneCount <= 0) {
                btnContinue.setVisibility(View.GONE);
                btnContinue.setOnClickListener(null);
            } else if (b.questionCount > 0 && b.doneCount >= b.questionCount) {
                btnContinue.setVisibility(View.VISIBLE);
                btnContinue.setText("重刷一遍");
                btnContinue.setOnClickListener(vv -> {
                    List<Long> ids = Db.questionIds(b.id);
                    if (ids.isEmpty()) {
                        Ui.toast(MainActivity.this, "题库为空");
                        return;
                    }
                    PracticeActivity.startPractice(MainActivity.this, b.id, ids, 0,
                            PracticeActivity.MODE_PRACTICE, "顺序练习", true, true);
                });
            } else {
                final int resumeIndex = Math.min(resumeIndex(b), Math.max(0, b.questionCount - 1));
                btnContinue.setVisibility(View.VISIBLE);
                btnContinue.setText("继续第 " + (resumeIndex + 1) + " 题");
                btnContinue.setOnClickListener(vv -> {
                    List<Long> ids = Db.questionIds(b.id);
                    if (ids.isEmpty()) {
                        Ui.toast(MainActivity.this, "题库为空");
                        return;
                    }
                    PracticeActivity.startPractice(MainActivity.this, b.id, ids,
                            Math.min(resumeIndex, ids.size() - 1),
                            PracticeActivity.MODE_PRACTICE, "顺序练习", true, true);
                });
            }
            return v;
        }
    }
}