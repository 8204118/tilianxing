/*
 * 题练星（TiLianXing）— 完全离线的本地题库刷题应用
 * 源码说明、题库格式与构建方式见仓库根目录 README.md
 */

package com.tilianxing.quiz.ui;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.Spinner;
import android.widget.TextView;

import com.tilianxing.quiz.R;
import com.tilianxing.quiz.core.DocxWriter;
import com.tilianxing.quiz.core.ParseResult;
import com.tilianxing.quiz.core.ParsedQuestion;
import com.tilianxing.quiz.core.QuestionType;
import com.tilianxing.quiz.core.SmartParser;
import com.tilianxing.quiz.core.XlsxWriter;
import com.tilianxing.quiz.data.Bank;
import com.tilianxing.quiz.data.Db;
import com.tilianxing.quiz.data.Prefs;
import com.tilianxing.quiz.ui.dialog.InputDialog;
import com.tilianxing.quiz.util.Ui;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 题库导入确认页。
 *
 * <p>只有在「已经拿到文件」时才会打开本页，页面上直接显示解析预览与入库选项：</p>
 * <ol>
 *   <li>首页选「本地文件」→ 系统文件选择器 → 带着 URI 进来（{@link #startWithUri}）</li>
 *   <li>首页选「链接导入」→ 输入链接后带 URL 进来（{@link #startWithUrl}），本页负责下载</li>
 *   <li>微信 / QQ / 文件管理器等「用其他应用打开」或系统分享传入的附件</li>
 * </ol>
 *
 * <p>没有任何输入时直接关闭：不再保留一个「尚未选择文件」的空页面。</p>
 */
public class ImportActivity extends BaseActivity {

    private static final int REQ_PICK = 301;
    private static final int REQ_TEMPLATE = 302;

    /** 首页传进来的本地文件 URI / 网络链接 */
    private static final String EXTRA_URI = "import_uri";
    private static final String EXTRA_URL = "import_url";

    /** 打开本页：本地文件（系统文件选择器或分享选中的文件） */
    public static void startWithUri(android.content.Context c, Uri uri) {
        c.startActivity(new Intent(c, ImportActivity.class).setData(uri));
    }

    /** 打开本页：网络链接，下载与解析都在本页完成 */
    public static void startWithUrl(android.content.Context c, String url) {
        c.startActivity(new Intent(c, ImportActivity.class)
                .putExtra(EXTRA_URL, url));
    }

    /** 网络下载上限：64MB，防止误填大文件链接导致内存/磁盘压力 */
    private static final long MAX_DOWNLOAD = 64L * 1024 * 1024;

    private TextView fileInfo, warnings, btnImport, btnPick, btnUrl;
    private EditText name;
    private LinearLayout chips, preview;
    private Spinner bankSpinner;
    private View nameRow;
    private ParseResult result;
    private File tmp;
    private boolean parsing;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_import);

        fileInfo = findViewById(R.id.fileInfo);
        name = findViewById(R.id.name);
        nameRow = findViewById(R.id.nameRow);
        bankSpinner = findViewById(R.id.bankSpinner);
        chips = findViewById(R.id.chips);
        warnings = findViewById(R.id.warnings);
        preview = findViewById(R.id.preview);
        btnImport = findViewById(R.id.btnImport);
        btnPick = findViewById(R.id.btnPickFile);
        btnUrl = findViewById(R.id.btnImportUrl);

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        findViewById(R.id.btnTemplate).setOnClickListener(v -> showTemplateMenu());
        btnImport.setOnClickListener(v -> doImport());
        btnPick.setOnClickListener(v -> pickFile());
        btnUrl.setOnClickListener(v -> promptUrl());

        setupBankSpinner();

        // 三种来源：分享/打开方式传入的附件、首页选好的本地文件、首页填好的链接
        Uri received = null;
        String url = null;
        Intent intent = getIntent();
        if (intent != null) {
            String action = intent.getAction();
            if (Intent.ACTION_VIEW.equals(action) && intent.getData() != null) {
                received = intent.getData();
            } else if (Intent.ACTION_SEND.equals(action)) {
                Object stream = intent.getParcelableExtra(Intent.EXTRA_STREAM);
                if (stream instanceof Uri) {
                    received = (Uri) stream;
                }
            }
            if (received == null && intent.getData() != null) {
                received = intent.getData();
            }
            url = intent.getStringExtra(EXTRA_URL);
        }

        if (received != null) {
            fileInfo.setText("正在解析文件…");
            parseUri(received);
        } else if (url != null && !url.trim().isEmpty()) {
            importFromUrl(url.trim());
        } else {
            // 没有任何输入就没有可做的事：直接关闭，不留空白页
            finish();
        }
    }


    private void setupBankSpinner() {
        List<String> items = new ArrayList<>();
        items.add("＋ 新建题库");
        for (Bank b : Db.listBanks()) {
            items.add(b.name);
        }
        ArrayAdapter<String> aa = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, items);
        aa.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        bankSpinner.setAdapter(aa);
        bankSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                nameRow.setVisibility(position == 0 ? View.VISIBLE : View.GONE);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
    }

    // ==================== 本地文件 ====================

    private void pickFile() {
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
            startActivityForResult(intent, REQ_PICK);
        } catch (Exception e) {
            Ui.toast(this, "无法打开文件选择器");
        }
    }

    // ==================== 网络链接 ====================

    /** 弹出输入框，让用户粘贴题库链接 */
    private void promptUrl() {
        InputDialog.show(this, "从链接导入题库", Prefs.lastImportUrl(),
                "https://example.com/tiku.json", url -> {
                    if (url != null && !url.trim().isEmpty()) importFromUrl(url.trim());
                });
    }

    /**
     * 下载并解析网络题库。
     * 支持 http / https，支持 302 跳转；扩展名缺失时按响应类型推断。
     */
    private void importFromUrl(final String rawUrl) {
        if (parsing) return;
        // 允许用户省略协议头，默认按 https 处理
        final String url = rawUrl.matches("(?i)^https?://.+") ? rawUrl : "https://" + rawUrl;
        Prefs.lastImportUrl(url);

        parsing = true;
        btnImport.setEnabled(false);
        warnings.setVisibility(View.GONE);
        fileInfo.setText("正在下载题库：\n" + url);

        new Thread(() -> {
            File file = null;
            try {
                Download d = download(url);
                file = d.file;
                final ParseResult r = SmartParser.parse(d.file, d.name);
                final String shownName = d.name;
                final File parsedFile = file;
                runOnUiThread(() -> showResult(shownName, parsedFile, r));
            } catch (final Exception e) {
                final File failed = file;
                runOnUiThread(() -> {
                    parsing = false;
                    if (failed != null) failed.delete();
                    String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                    fileInfo.setText("链接导入失败：" + msg
                            + "\n\n请确认链接可以直接下载到文件（不是网页），且格式为 .json / .xlsx / .docx / .txt。");
                    Ui.toast(ImportActivity.this, "链接导入失败：" + msg);
                });
            }
        }).start();
    }

    /** 下载结果：缓存文件 + 文件名 */
    private static final class Download {
        final File file;
        final String name;

        Download(File file, String name) {
            this.file = file;
            this.name = name;
        }
    }

    /** 真正的下载逻辑（运行在子线程） */
    private Download download(String url) throws IOException {
        HttpURLConnection conn = null;
        try {
            URL u = new URL(url);
            String scheme = u.getProtocol() == null ? "" : u.getProtocol().toLowerCase();
            if (!"http".equals(scheme) && !"https".equals(scheme)) {
                throw new IOException("仅支持 http / https 链接");
            }
            conn = (HttpURLConnection) u.openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "TiLianXing/1.0 (Android)");
            conn.setRequestProperty("Accept", "*/*");

            int code = conn.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                throw new IOException("服务器返回 HTTP " + code);
            }
            int length = conn.getContentLength();
            if (length > MAX_DOWNLOAD) {
                throw new IOException("文件过大（" + (length / 1024 / 1024) + "MB），上限 64MB");
            }

            String fileName = resolveFileName(conn, u);
            String ext = extensionOf(fileName);
            File f = File.createTempFile("import_url_", ext, getCacheDir());

            InputStream in = conn.getInputStream();
            FileOutputStream out = new FileOutputStream(f);
            byte[] buf = new byte[64 * 1024];
            long total = 0;
            int n;
            try {
                while ((n = in.read(buf)) > 0) {
                    total += n;
                    if (total > MAX_DOWNLOAD) {
                        throw new IOException("文件超过 64MB 上限");
                    }
                    out.write(buf, 0, n);
                }
            } finally {
                try {
                    out.close();
                } catch (Exception ignored) {
                }
                try {
                    in.close();
                } catch (Exception ignored) {
                }
            }
            if (total == 0) throw new IOException("下载内容为空");
            return new Download(f, fileName);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** 文件名推断：优先 Content-Disposition，其次 URL 路径，最后按响应类型猜扩展名 */
    private String resolveFileName(HttpURLConnection conn, URL u) {
        String name = null;
        String disposition = conn.getHeaderField("Content-Disposition");
        if (disposition != null) {
            int i = disposition.toLowerCase().indexOf("filename=");
            if (i >= 0) {
                name = disposition.substring(i + "filename=".length()).trim();
                if (name.startsWith("\"") && name.endsWith("\"") && name.length() > 2) {
                    name = name.substring(1, name.length() - 1);
                }
                name = urlDecode(name);
            }
        }
        if (name == null || name.trim().isEmpty()) {
            String path = u.getPath();
            if (path != null) {
                int slash = path.lastIndexOf('/');
                if (slash >= 0 && slash + 1 < path.length()) {
                    name = urlDecode(path.substring(slash + 1));
                }
            }
        }
        if (name == null || name.trim().isEmpty()) {
            name = "网络题库";
        }
        name = name.replaceAll("[\\\\/:*?\"<>|]", "_");
        if (name.lastIndexOf('.') < 0) {
            name = name + guessExtension(conn.getContentType());
        }
        return name;
    }

    private static String urlDecode(String s) {
        try {
            return URLDecoder.decode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    /** 依据 Content-Type 猜扩展名；猜不到时用 .txt（解析器会再按内容判断是否为 JSON） */
    private static String guessExtension(String contentType) {
        String ct = contentType == null ? "" : contentType.toLowerCase();
        if (ct.contains("json")) return ".json";
        if (ct.contains("sheet") || ct.contains("excel")) return ".xlsx";
        if (ct.contains("wordprocessingml") || ct.contains("msword")) return ".docx";
        if (ct.contains("csv")) return ".csv";
        return ".txt";
    }

    // ==================== 模板导出 ====================

    private void showTemplateMenu() {
        PopupMenu pm = new PopupMenu(this, findViewById(R.id.btnTemplate));
        pm.getMenu().add("导出 JSON 模板（单选/多选/判断）");
        pm.getMenu().add("导出空白模板（xlsx）");
        pm.getMenu().add("导出示例模板（xlsx）");
        pm.getMenu().add("导出导入模板（Word / docx，可贴图）");
        pm.setOnMenuItemClickListener(item -> {
            String t = item.getTitle().toString();
            if (t.contains("JSON")) {
                exportTemplateJson();
            } else if (t.contains("Word")) {
                exportTemplateWord();
            } else {
                exportTemplate(t.contains("示例"));
            }
            return true;
        });
        pm.show();
    }

    private void exportTemplateJson() {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/json");
        intent.putExtra(Intent.EXTRA_TITLE, "题练星题库模板.json");
        startActivityForResult(intent, REQ_TEMPLATE);
    }

    private void exportTemplate(boolean sample) {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        intent.putExtra(Intent.EXTRA_TITLE, sample ? "刷题导入模板_示例.xlsx" : "刷题导入模板.xlsx");
        startActivityForResult(intent, REQ_TEMPLATE);
    }

    private void exportTemplateWord() {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        intent.putExtra(Intent.EXTRA_TITLE, "刷题导入模板_Word版.docx");
        startActivityForResult(intent, REQ_TEMPLATE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK) {
            if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) {
                // 取消换文件：保持当前已解析的内容不动
                return;
            }
            fileInfo.setText("正在解析文件…");
            parseUri(data.getData());
        } else if (requestCode == REQ_TEMPLATE && resultCode == Activity.RESULT_OK && data != null && data.getData() != null) {
            try {
                OutputStream os = getContentResolver().openOutputStream(data.getData());
                if (os != null) {
                    String name = queryName(data.getData());
                    if (name != null && name.toLowerCase().endsWith(".json")) {
                        writeJsonTemplate(os);
                    } else if (name != null && name.toLowerCase().endsWith(".docx")) {
                        DocxWriter.writeTemplate(os);
                    } else {
                        XlsxWriter.write(os, "模板", templateRows());
                    }
                    os.close();
                    Ui.toast(this, "模板已导出");
                }
            } catch (Exception e) {
                Ui.toast(this, "导出失败：" + e.getMessage());
            }
        }
    }

    /** 写出 JSON 模板（UTF-8，无 BOM） */
    private void writeJsonTemplate(OutputStream os) throws IOException {
        OutputStreamWriter w = new OutputStreamWriter(os, StandardCharsets.UTF_8);
        w.write(JSON_TEMPLATE);
        w.flush();
    }

    // ==================== 统一解析 ====================

    /** 统一解析入口：复制到缓存后解析（支持 SAF / 微信 FileProvider 等来源） */
    private void parseUri(final Uri uri) {
        if (parsing) return;
        parsing = true;
        final String displayName = queryName(uri);
        new Thread(() -> {
            try {
                InputStream in = getContentResolver().openInputStream(uri);
                if (in == null) throw new Exception("无法读取该文件（可能已被清理）");
                String ext = extensionOf(displayName);
                File f = File.createTempFile("import_", ext, getCacheDir());
                FileOutputStream fos = new FileOutputStream(f);
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) fos.write(buf, 0, n);
                fos.close();
                in.close();
                final ParseResult r = SmartParser.parse(f, displayName);
                runOnUiThread(() -> showResult(displayName, f, r));
            } catch (final Exception e) {
                runOnUiThread(() -> {
                    parsing = false;
                    String msg = friendlyError(e);
                    fileInfo.setText("解析失败：" + msg + "\n\n" + IMPORT_HINT);
                    Ui.toast(this, "解析失败：" + msg);
                });
            }
        }).start();
    }

    /** 附件导入失败时的通用操作指引 */
    private static final String IMPORT_HINT =
            "微信/QQ 附件请用「用其他应用打开」的方式导入：在聊天中点开附件 → 右上角“···” → 其他应用打开 → 选择本应用。";

    /**
     * 把系统异常翻译成用户看得懂的话。
     * 比如外部应用只传了未授权的 content:// 时，系统抛的是
     * "Permission Denial: opening provider ... requires that you obtain access ..."，
     * 原文对用户没有任何指导意义，这里换成中文操作建议。
     */
    private static String friendlyError(Exception e) {
        String raw = e.getMessage() == null ? "" : e.getMessage();
        if (e instanceof SecurityException || raw.contains("Permission Denial")
                || raw.contains("requires that you obtain access")) {
            return "没有读取该文件的权限。请改用「选择本地文件」重新挑选，或在文件管理器里用「用其他应用打开」导入。";
        }
        if (e instanceof java.io.FileNotFoundException || raw.contains("ENOENT")
                || raw.contains("No such file")) {
            return "文件不存在或已被移动，请重新选择。";
        }
        return raw.isEmpty() ? "无法读取该文件" : raw;
    }

    private String queryName(Uri uri) {
        try (android.database.Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    String s = c.getString(idx);
                    if (s != null) return s;
                }
            }
        } catch (Exception ignored) {
        }
        String p = uri.getLastPathSegment();
        return p == null ? "题库文件" : p;
    }

    private String extensionOf(String name) {
        int i = name.lastIndexOf('.');
        String ext = i >= 0 ? name.substring(i) : ".txt";
        if (ext.length() > 6) ext = ".txt";
        return ext;
    }

    private void showResult(String fileName, File tmpFile, ParseResult r) {
        parsing = false;
        this.tmp = tmpFile;
        this.result = r;

        // 题库名优先用 JSON 里自带的 name/title，其次用文件名
        String base = r.bankName != null && !r.bankName.trim().isEmpty() ? r.bankName.trim() : fileName;
        int i = base.lastIndexOf('.');
        if (i > 0) base = base.substring(0, i);
        if (base.length() > 20) base = base.substring(0, 20);
        name.setText(base);
        fileInfo.setText(fileName + "（" + r.totalRows + " 条数据）");

        chips.removeAllViews();
        chips.addView(Ui.chipColor(this, "共 " + r.questions.size() + " 题",
                Ui.attrColor(this, R.attr.tlPrimary), Ui.attrColor(this, R.attr.tlPrimaryBg)));
        int[] counts = r.counts();
        for (int t = 0; t < QuestionType.COUNT; t++) {
            if (counts[t] > 0) {
                chips.addView(Ui.chip(this, QuestionType.SHORT_NAMES[t] + " " + counts[t],
                        R.attr.tlTextSub, R.attr.tlChipBg));
            }
        }
        if (r.warnings.size() > 0) {
            warnings.setVisibility(View.VISIBLE);
            StringBuilder sb = new StringBuilder("⚠ 跳过 " + r.warnings.size() + " 处：");
            int shown = 0;
            for (String w : r.warnings) {
                if (shown++ >= 6) break;
                sb.append("\n").append(w);
            }
            if (r.warnings.size() > 6) sb.append("\n…共 ").append(r.warnings.size()).append(" 条");
            warnings.setText(sb.toString());
        } else {
            warnings.setVisibility(View.GONE);
        }
        for (String info : r.infos) {
            fileInfo.append("\n· " + info);
        }

        preview.removeAllViews();
        int max = Math.min(30, r.questions.size());
        for (int k = 0; k < max; k++) {
            preview.addView(buildPreviewRow(r.questions.get(k)));
        }
        if (r.questions.isEmpty()) {
            TextView t = Ui.text(this, "解析后未得到有效题目，请检查文件格式", 14, R.attr.tlTextSub, 0);
            preview.addView(t);
        }

        btnImport.setEnabled(!r.questions.isEmpty());
        btnImport.setText("导入 " + r.questions.size() + " 题");
    }

    private View buildPreviewRow(ParsedQuestion q) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setBackground(Ui.bg(Ui.attrColor(this, R.attr.tlSurface), Ui.dp(this, 12)));
        row.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Ui.dp(this, 8);
        row.setLayoutParams(lp);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        row.addView(head);

        head.addView(Ui.chipColor(this, QuestionType.SHORT_NAMES[q.type],
                Ui.attrColor(this, R.attr.tlOnPrimary), typeBg(q.type)));
        if (q.category != null && !q.category.isEmpty()) {
            TextView cat = Ui.chip(this, q.category, R.attr.tlTextSub, R.attr.tlChipBg);
            LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            chipLp.leftMargin = Ui.dp(this, 6);
            cat.setLayoutParams(chipLp);
            head.addView(cat);
        }

        TextView content = makeText(q.content, 14, R.attr.tlText);
        content.setPadding(0, Ui.dp(this, 6), 0, 0);
        row.addView(content);

        if (!q.options.isEmpty()) {
            TextView opt = makeText(optionSummary(q), 12, R.attr.tlTextSub);
            opt.setPadding(0, Ui.dp(this, 2), 0, 0);
            row.addView(opt);
        }
        TextView ans = makeText("答案：" + com.tilianxing.quiz.core.AnswerUtil.answerDisplay(q.type, q.answer),
                12, R.attr.tlPrimary);
        ans.setPadding(0, Ui.dp(this, 2), 0, 0);
        row.addView(ans);
        return row;
    }

    private String optionSummary(ParsedQuestion q) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < q.options.size(); i++) {
            if (i > 0) sb.append("   ");
            sb.append((char) ('A' + i)).append(". ").append(q.options.get(i));
        }
        return sb.toString();
    }

    private TextView makeText(String s, float sp, int colorAttr) {
        TextView t = new TextView(this);
        // 富文本渲染：上下标自绘、HTML 实体解码、波浪规范化（预览与练习页显示一致）
        t.setText(com.tilianxing.quiz.util.TextUtil.rich(s));
        t.setTextSize(sp);
        t.setTextColor(Ui.attrColor(this, colorAttr));
        return t;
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

    private void doImport() {
        if (result == null || result.questions.isEmpty()) return;
        int pos = bankSpinner.getSelectedItemPosition();
        long bankId;
        String msg;
        if (pos <= 0) {
            String bankName = name.getText().toString().trim();
            if (bankName.isEmpty()) {
                Ui.toast(this, "请填写题库名称");
                return;
            }
            bankId = Db.createBank(bankName, "导入");
            msg = "导入成功：" + result.questions.size() + " 题";
        } else {
            List<Bank> banks = Db.listBanks();
            if (pos - 1 >= banks.size()) {
                Ui.toast(this, "题库状态已变化，请重试");
                return;
            }
            bankId = banks.get(pos - 1).id;
            msg = "已追加 " + result.questions.size() + " 题到「" + banks.get(pos - 1).name + "」";
        }
        Db.importQuestions(bankId, result.questions);
        if (tmp != null) tmp.delete();
        Ui.toast(this, msg);
        BankHomeActivity.start(this, bankId);
        finish();
    }

    private List<String[]> templateRows() {
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[]{"题型", "题目", "选项A", "选项B", "选项C", "选项D", "选项E", "选项F",
                "答案", "解析", "分类"});
        rows.add(new String[]{"单选题", "示例：OSI 参考模型共分为几层？", "4层", "5层", "6层", "7层", "", "",
                "C", "物理层到应用层共 7 层。", "网络基础"});
        rows.add(new String[]{"多选题", "示例：下列属于传输层协议的有？", "IP", "TCP", "UDP", "ICMP", "", "",
                "BC", "IP/ICMP 属于网络层。", "网络基础"});
        rows.add(new String[]{"判断题", "示例：UDP 是面向连接的协议。", "", "", "", "", "", "",
                "错", "UDP 为无连接协议。", "网络基础"});
        rows.add(new String[]{"填空题", "示例：IPv4 地址由____位二进制数组成。", "", "", "", "", "", "",
                "32", "多个答案用 || 分隔。", "网络基础"});
        rows.add(new String[]{"简答题", "示例：简述 ping 命令的作用。", "", "", "", "", "", "",
                "检测目标主机是否可达及往返时延。", "简答题不参与自动判分。", "网络检测"});
        rows.add(new String[]{"排序题", "示例：将 TCP 三次握手步骤按发生顺序排列（点击选项排序作答）。",
                "客户端回复 ACK 确认", "服务端回复 SYN+ACK", "客户端发送 SYN 请求", "", "", "",
                "CBA", "答案为正确顺序的字母串，字母数须等于选项数。", "网络基础"});
        rows.add(new String[]{"看图题", "示例：看图回答（图片请在 Word 模板表格内贴图，应用内自动提取）。",
                "", "", "", "", "", "",
                "看图作答后自评；建议配合题干图片出题。", "看图题看图作答+自评，不参与考试自动判分。", "网络与交换"});
        return rows;
    }

    /** JSON 题库模板：仅包含单选 / 多选 / 判断三种题型 */
    private static final String JSON_TEMPLATE =
            "[\n"
                    + "  {\n"
                    + "    \"stem\": \"OSI 参考模型共分为几层？\",\n"
                    + "    \"type\": \"单选题\",\n"
                    + "    \"options\": [\"4 层\", \"5 层\", \"6 层\", \"7 层\"],\n"
                    + "    \"answer\": [\"D\"],\n"
                    + "    \"analysis\": \"从物理层到应用层共 7 层。\",\n"
                    + "    \"category\": \"网络基础\"\n"
                    + "  },\n"
                    + "  {\n"
                    + "    \"stem\": \"下列属于传输层协议的有？\",\n"
                    + "    \"type\": \"多选题\",\n"
                    + "    \"options\": [\"IP\", \"TCP\", \"UDP\", \"ICMP\"],\n"
                    + "    \"answer\": [\"B\", \"C\"],\n"
                    + "    \"analysis\": \"IP、ICMP 属于网络层。\",\n"
                    + "    \"category\": \"网络基础\"\n"
                    + "  },\n"
                    + "  {\n"
                    + "    \"stem\": \"UDP 是面向连接的协议。\",\n"
                    + "    \"type\": \"判断题\",\n"
                    + "    \"answer\": [\"错误\"],\n"
                    + "    \"analysis\": \"UDP 为无连接协议。\",\n"
                    + "    \"category\": \"网络基础\"\n"
                    + "  }\n"
                    + "]\n";
}
