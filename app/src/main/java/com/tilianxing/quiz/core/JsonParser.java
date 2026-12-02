/*
 * 题练星（TiLianXing）— 完全离线的本地题库刷题应用
 * 源码说明、题库格式与构建方式见仓库根目录 README.md
 */

package com.tilianxing.quiz.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * JSON 题库解析器。
 *
 * <p>面向“只含单选题 / 多选题 / 判断题”的轻量 JSON 题库，字段命名尽量宽松，
 * 常见的三种写法都能识别：</p>
 *
 * <pre>
 * // 形态一：顶层直接是题目数组
 * [
 *   {"stem": "题干", "type": "单选题", "options": ["A选项", "B选项"], "answer": ["A"]}
 * ]
 *
 * // 形态二：带题库信息
 * {"name": "题库名", "questions": [ ... ]}
 *
 * // 形态三：题目数组挂在 data / list / items 下
 * {"data": [ ... ]}
 * </pre>
 *
 * <p>字段别名：</p>
 * <ul>
 *   <li>题干：stem / 题干 / question / title / content / 题目</li>
 *   <li>题型：type / 题型 / questionType</li>
 *   <li>选项：options / 选项 / choices / opts</li>
 *   <li>答案：answer / answers / 答案 / correct / correctAnswer</li>
 *   <li>解析：analysis / explanation / 解析 / explain / note</li>
 *   <li>分类：category / 分类 / chapter / 章节 / subject</li>
 * </ul>
 *
 * <p>答案既可以是字母（A、AB），也可以是选项原文（“FAM模式”），
 * 判断题支持 对/错、正确/错误、√/×、T/F、A/B、true/false。</p>
 */
public final class JsonParser {

    /** 选项列表最多保留 6 项（与题库库表、界面 A-F 显示保持一致） */
    private static final int MAX_OPTIONS = 6;

    /** 解析入口：从文件读取（自动识别 UTF-8 / GBK） */
    public ParseResult parse(File f) throws IOException {
        return parse(readText(f));
    }

    /** 解析入口：直接解析 JSON 文本 */
    public static ParseResult parse(String json) throws IOException {
        ParseResult out = new ParseResult();
        if (json == null || json.trim().isEmpty()) {
            throw new IOException("JSON 内容为空");
        }

        Object root;
        try {
            root = new JSONTokener(stripBom(json)).nextValue();
        } catch (JSONException e) {
            throw new IOException("JSON 格式不正确：" + e.getMessage());
        }

        JSONArray arr = null;
        if (root instanceof JSONArray) {
            arr = (JSONArray) root;
        } else if (root instanceof JSONObject) {
            JSONObject obj = (JSONObject) root;
            out.bankName = firstString(obj, "name", "题库", "题库名称", "title", "bank", "bankName");
            arr = firstArray(obj, "questions", "data", "list", "items", "题目", "questionList");
            if (arr == null) {
                // 单个题目对象
                arr = new JSONArray();
                arr.put(obj);
            }
        } else {
            throw new IOException("JSON 根节点既不是数组也不是对象，无法作为题库导入");
        }

        out.totalRows = arr.length();
        out.infos.add("已按 JSON 题库格式解析（支持单选题 / 多选题 / 判断题）");

        for (int i = 0; i < arr.length(); i++) {
            Object item = arr.opt(i);
            if (!(item instanceof JSONObject)) {
                out.warnings.add("第" + (i + 1) + "题：不是合法的题目对象，已跳过");
                continue;
            }
            ParsedQuestion q = mapQuestion((JSONObject) item, i + 1, out);
            if (q != null) out.questions.add(q);
        }

        if (out.questions.isEmpty()) {
            out.warnings.add("未解析到有效题目，请对照模板检查字段名与答案格式");
        }
        return out;
    }

    /**
     * 单个题目对象 → 题目实体。
     *
     * @param rowNo 题号（1 起，用于提示信息）
     * @return 解析成功返回题目，失败返回 null 并写入 warnings
     */
    private static ParsedQuestion mapQuestion(JSONObject obj, int rowNo, ParseResult out) {
        String content = firstString(obj, "stem", "题干", "question", "title", "content", "题目");
        if (content == null || content.trim().isEmpty()) {
            out.warnings.add("第" + rowNo + "题：缺少题干（stem），已跳过");
            return null;
        }

        String typeText = firstString(obj, "type", "题型", "questionType", "question_type", "kind");
        List<String> options = readOptions(obj);
        List<String> answers = readAnswers(obj);
        String analysis = firstString(obj, "analysis", "explanation", "解析", "explain", "note");
        String category = firstString(obj, "category", "分类", "chapter", "章节", "subject", "科目");

        int type = resolveType(typeText, options, answers);
        if (type < 0) {
            out.warnings.add("第" + rowNo + "题：无法识别题型，已跳过（仅支持单选题 / 多选题 / 判断题）");
            return null;
        }
        if (type == QuestionType.FILL || type == QuestionType.SHORT
                || type == QuestionType.SORT || type == QuestionType.LOOK) {
            out.warnings.add("第" + rowNo + "题：题型不在 JSON 支持范围内，已跳过（仅支持单选题 / 多选题 / 判断题）");
            return null;
        }

        ParsedQuestion q = new ParsedQuestion();
        q.type = type;
        q.content = AnswerUtil.stripNumbering(content.trim());
        q.analysis = trimToEmpty(analysis);
        q.category = trimToEmpty(category);
        q.sourceRow = rowNo;

        if (type == QuestionType.JUDGE) {
            String judge = AnswerUtil.normalizeJudge(answers.isEmpty() ? "" : answers.get(0));
            if (judge.isEmpty()) {
                out.warnings.add("第" + rowNo + "题：判断题答案无效（应填 对/错、正确/错误、√/×、T/F 等），已跳过");
                return null;
            }
            q.options.add("正确");
            q.options.add("错误");
            q.answer = judge;
            return q;
        }

        // 单选 / 多选
        if (options.size() < 2) {
            out.warnings.add("第" + rowNo + "题：选项不足（至少 2 个），已跳过");
            return null;
        }
        String letters = resolveChoiceLetters(answers, options);
        if (letters.isEmpty()) {
            out.warnings.add("第" + rowNo + "题：答案缺失或无法对应到选项，已跳过");
            return null;
        }
        if (type == QuestionType.SINGLE && letters.length() > 1) {
            q.type = QuestionType.MULTI;
            out.infos.add("第" + rowNo + "题：答案为多个选项，已按多选题处理");
        }
        if (letters.charAt(letters.length() - 1) - 'A' >= options.size()) {
            out.warnings.add("第" + rowNo + "题：答案超出选项范围，已跳过");
            return null;
        }
        q.options = new ArrayList<>(options);
        q.answer = letters;
        return q;
    }

    /** 题型识别：中文题型文本优先，其次英文关键字，最后按选项/答案推断 */
    private static int resolveType(String typeText, List<String> options, List<String> answers) {
        int type = QuestionType.fromText(typeText);
        if (type >= 0) return type;

        if (typeText != null) {
            String k = typeText.trim().toLowerCase(Locale.ROOT).replace("_", "").replace("-", "");
            if (k.startsWith("single") || k.equals("radio") || k.equals("choice")) return QuestionType.SINGLE;
            if (k.startsWith("multi") || k.equals("multiple") || k.equals("checkbox")) return QuestionType.MULTI;
            if (k.equals("judge") || k.equals("tf") || k.equals("truefalse")
                    || k.equals("boolean") || k.equals("judgement")) return QuestionType.JUDGE;
        }

        // 无题型字段：先排除 AI 判断题，再按答案个数判断单选 / 多选
        if (options.isEmpty()) {
            return AnswerUtil.normalizeJudge(answers.isEmpty() ? "" : answers.get(0)).isEmpty()
                    ? QuestionType.SINGLE : QuestionType.JUDGE;
        }
        if (options.size() == 2
                && AnswerUtil.looksJudgeOption(options.get(0))
                && AnswerUtil.looksJudgeOption(options.get(1))) {
            return QuestionType.JUDGE;
        }
        String letters = resolveChoiceLetters(answers, options);
        return letters.length() > 1 ? QuestionType.MULTI : QuestionType.SINGLE;
    }

    /**
     * 答案 → 选项字母串（升序去重）。
     * 支持 “A”、“AC”、“A、C”、选项原文、从 0 或 1 开始的序号。
     */
    static String resolveChoiceLetters(List<String> answers, List<String> options) {
        StringBuilder sb = new StringBuilder();
        for (String raw : answers) {
            if (raw == null) continue;
            String t = AnswerUtil.toHalfWidth(raw).trim();
            if (t.isEmpty()) continue;

            if (t.matches("(?i)^[A-F]$")) {
                sb.append(t.toUpperCase(Locale.ROOT));
                continue;
            }
            if (t.matches("^\\d{1,2}$")) {
                int n = Integer.parseInt(t);
                if (n >= 0 && n < options.size()) {
                    sb.append((char) ('A' + n));
                    continue;
                }
                if (n >= 1 && n <= options.size()) {
                    sb.append((char) ('A' + n - 1));
                    continue;
                }
            }
            int idx = indexOfOption(t, options);
            if (idx >= 0) {
                sb.append((char) ('A' + idx));
                continue;
            }
            // 兜底：从文本里提取字母（如 "答案：A"）
            String letters = AnswerUtil.extractLetters(t);
            if (!letters.isEmpty()) sb.append(letters);
        }
        return AnswerUtil.extractLetters(sb.toString());
    }

    /** 选项原文匹配（忽略大小写、空白与首尾标点） */
    private static int indexOfOption(String text, List<String> options) {
        String a = normalizeOptionText(text);
        for (int i = 0; i < options.size(); i++) {
            if (normalizeOptionText(options.get(i)).equals(a)) return i;
        }
        return -1;
    }

    private static String normalizeOptionText(String s) {
        return AnswerUtil.toHalfWidth(s == null ? "" : s)
                .replaceAll("\\s+", "")
                .replaceAll("[。．.,，;；:：、]+$", "")
                .toLowerCase(Locale.ROOT);
    }

    /** 读取选项数组，兼容字符串数组与 {key,text} 对象数组 */
    private static List<String> readOptions(JSONObject obj) {
        List<String> list = new ArrayList<>();
        JSONArray arr = firstArray(obj, "options", "选项", "choices", "opts", "optionList");
        if (arr == null) return list;
        for (int i = 0; i < arr.length() && list.size() < MAX_OPTIONS; i++) {
            Object o = arr.opt(i);
            String text;
            if (o instanceof JSONObject) {
                JSONObject opt = (JSONObject) o;
                text = firstString(opt, "text", "content", "value", "label", "title", "选项");
                if (text == null || text.trim().isEmpty()) {
                    text = firstString(opt, "key", "option", "id");
                }
            } else {
                text = o == null || o == JSONObject.NULL ? "" : String.valueOf(o);
            }
            list.add(stripOptionPrefix(text));
        }
        return list;
    }

    /** 去掉选项自带的 “A.”、“A、”、“(A)” 前缀，避免界面上重复显示 */
    private static String stripOptionPrefix(String s) {
        if (s == null) return "";
        return s.trim()
                .replaceFirst("^(?i)[（(]?[A-F][）)]?\\s*[.、．:：]\\s*", "")
                .trim();
    }

    /** 读取答案，统一转为字符串列表（支持单值、数组、数字） */
    private static List<String> readAnswers(JSONObject obj) {
        List<String> list = new ArrayList<>();
        Object v = firstValue(obj, "answer", "answers", "答案", "correct", "correctAnswer", "correct_answer", "right");
        if (v == null || v == JSONObject.NULL) return list;
        if (v instanceof JSONArray) {
            JSONArray arr = (JSONArray) v;
            for (int i = 0; i < arr.length(); i++) {
                Object o = arr.opt(i);
                if (o == null || o == JSONObject.NULL) continue;
                list.add(String.valueOf(o));
            }
        } else {
            list.add(String.valueOf(v));
        }
        return list;
    }

    // ==================== JSON 取值小工具 ====================

    private static Object firstValue(JSONObject obj, String... keys) {
        for (String k : keys) {
            if (obj.has(k)) {
                Object v = obj.opt(k);
                if (v != null && v != JSONObject.NULL) return v;
            }
        }
        return null;
    }

    /** 取字符串字段：保留原文标点（题干里的中文标点不能被转成半角） */
    private static String firstString(JSONObject obj, String... keys) {
        Object v = firstValue(obj, keys);
        if (v == null) return null;
        if (v instanceof JSONArray) return null;
        return String.valueOf(v).trim();
    }

    private static JSONArray firstArray(JSONObject obj, String... keys) {
        for (String k : keys) {
            JSONArray a = obj.optJSONArray(k);
            if (a != null) return a;
        }
        return null;
    }

    private static String trimToEmpty(String s) {
        return s == null ? "" : s.trim();
    }

    private static String stripBom(String s) {
        return s.charAt(0) == '\uFEFF' ? s.substring(1) : s;
    }

    /** 读取文本文件：优先 UTF-8，非法 UTF-8 时回退 GBK（部分 Windows 导出的题库是 GBK） */
    static String readText(File f) throws IOException {
        byte[] bytes = readAll(f);
        String utf8 = new String(bytes, Charset.forName("UTF-8"));
        if (Arrays.equals(utf8.getBytes(Charset.forName("UTF-8")), bytes)) {
            return utf8;
        }
        try {
            return new String(bytes, Charset.forName("GBK"));
        } catch (Exception e) {
            return utf8;
        }
    }

    private static byte[] readAll(File f) throws IOException {
        if (!f.isFile()) throw new IOException("文件不存在");
        if (f.length() > 64L * 1024 * 1024) throw new IOException("文件过大（超过 64MB）");
        try (FileInputStream in = new FileInputStream(f);
             ByteArrayOutputStream bos = new ByteArrayOutputStream((int) Math.min(f.length(), 1 << 20))) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        }
    }
}
