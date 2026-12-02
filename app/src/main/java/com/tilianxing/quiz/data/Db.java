/*
 * 题练星（TiLianXing）— 完全离线的本地题库刷题应用
 * 源码说明、题库格式与构建方式见仓库根目录 README.md
 */

package com.tilianxing.quiz.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import com.tilianxing.quiz.core.AnswerUtil;
import com.tilianxing.quiz.core.ParsedQuestion;
import com.tilianxing.quiz.core.QuestionType;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 本地数据库（SQLite）：题库 / 答题记录 / 错题 / 收藏 / 考试 */
public final class Db {

    private static volatile SQLiteDatabase sDb;
    private static volatile Context sCtx;

    private Db() {}

    public static void init(Context context) {
        if (sDb == null) {
            synchronized (Db.class) {
                if (sDb == null) {
                    sCtx = context.getApplicationContext();
                    sDb = new OpenHelper(sCtx).getWritableDatabase();
                }
            }
        }
    }

    /** 覆盖恢复前关闭数据库，释放文件句柄，便于替换 db 文件 */
    public static void closeForRestore() {
        synchronized (Db.class) {
            if (sDb != null) {
                try {
                    sDb.close();
                } catch (Exception ignored) {
                }
                sDb = null;
            }
        }
    }

    static SQLiteDatabase db() {
        if (sDb == null) throw new IllegalStateException("Db.init 未调用");
        return sDb;
    }

    /** 仅供单元测试：释放单例（每个用例重建 Application 时调用） */
    public static void resetForTest() {        synchronized (Db.class) {
            if (sDb != null) {
                try {
                    sDb.close();
                } catch (Exception ignored) {
                }
                sDb = null;
            }
        }
    }

    private static class OpenHelper extends SQLiteOpenHelper {
        OpenHelper(Context c) {
            super(c, "tilianxing_quiz.db", null, 3);
        }

        @Override
        public void onCreate(SQLiteDatabase d) {
            d.execSQL("CREATE TABLE banks("
                    + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                    + "name TEXT NOT NULL,"
                    + "source TEXT DEFAULT '',"
                    + "created_at INTEGER,"
                    + "last_at INTEGER DEFAULT 0)");
            d.execSQL("CREATE TABLE questions("
                    + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                    + "bank_id INTEGER NOT NULL,"
                    + "qindex INTEGER,"
                    + "type INTEGER NOT NULL,"
                    + "content TEXT NOT NULL,"
                    + "options TEXT DEFAULT '[]',"
                    + "answer TEXT DEFAULT '',"
                    + "analysis TEXT DEFAULT '',"
                    + "category TEXT DEFAULT '',"
                    + "flagged INTEGER DEFAULT 0,"
                    + "img_paths TEXT DEFAULT '[]')");
            d.execSQL("CREATE INDEX idx_q_bank ON questions(bank_id, qindex)");
            d.execSQL("CREATE TABLE records("
                    + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                    + "bank_id INTEGER,"
                    + "question_id INTEGER,"
                    + "mode INTEGER DEFAULT 0,"
                    + "user_answer TEXT,"
                    + "correct INTEGER DEFAULT 0,"
                    + "answered_at INTEGER)");
            d.execSQL("CREATE INDEX idx_rec_q ON records(question_id)");
            d.execSQL("CREATE INDEX idx_rec_time ON records(answered_at)");
            d.execSQL("CREATE TABLE wrongs("
                    + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                    + "bank_id INTEGER,"
                    + "question_id INTEGER UNIQUE,"
                    + "wrong_count INTEGER DEFAULT 1,"
                    + "resolved INTEGER DEFAULT 0,"
                    + "updated_at INTEGER)");
            d.execSQL("CREATE TABLE favs("
                    + "bank_id INTEGER,"
                    + "question_id INTEGER,"
                    + "created_at INTEGER,"
                    + "PRIMARY KEY(bank_id, question_id))");
            d.execSQL("CREATE TABLE exams("
                    + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                    + "bank_id INTEGER,"
                    + "name TEXT,"
                    + "total INTEGER,"
                    + "done INTEGER,"
                    + "correct INTEGER,"
                    + "score REAL,"
                    + "full REAL,"
                    + "duration INTEGER,"
                    + "finished_at INTEGER,"
                    + "wrong_ids TEXT DEFAULT '[]',"
                    + "detail TEXT DEFAULT '[]',"
                    + "snapshot TEXT DEFAULT '[]')");
            d.execSQL("CREATE TABLE progress("
                    + "bank_id INTEGER PRIMARY KEY,"
                    + "last_qid INTEGER,"
                    + "updated_at INTEGER)");
        }

        @Override
        public void onUpgrade(SQLiteDatabase d, int oldVersion, int newVersion) {
            if (oldVersion < 2) {
                // v2：题目携带图片（看图题 / 题干配图，来自 docx 表格内嵌图）
                try {
                    d.execSQL("ALTER TABLE questions ADD COLUMN img_paths TEXT DEFAULT '[]'");
                } catch (Exception ignored) {
                }
            }
            if (oldVersion < 3) {
                // v3：考试记录保存整份答题卡快照，供「考试复盘」回看每题选项与作答
                try {
                    d.execSQL("ALTER TABLE exams ADD COLUMN snapshot TEXT DEFAULT '[]'");
                } catch (Exception ignored) {
                }
            }
        }
    }

    // ==================== 题库 ====================

    public static List<Bank> listBanks() {
        List<Bank> out = new ArrayList<>();
        Cursor c = db().rawQuery("SELECT b.id, b.name, b.source, b.created_at, b.last_at,"
                + " (SELECT COUNT(*) FROM questions q WHERE q.bank_id = b.id),"
                + " (SELECT COUNT(DISTINCT r.question_id) FROM records r WHERE r.bank_id = b.id),"
                + " (SELECT COUNT(*) FROM records r WHERE r.bank_id = b.id AND r.correct = 1),"
                + " (SELECT COUNT(*) FROM records r WHERE r.bank_id = b.id)"
                + " FROM banks b ORDER BY b.last_at DESC, b.id DESC", null);
        while (c.moveToNext()) {
            Bank b = new Bank();
            b.id = c.getLong(0);
            b.name = c.getString(1);
            b.source = c.getString(2);
            b.createdAt = c.getLong(3);
            b.lastAt = c.getLong(4);
            b.questionCount = c.getInt(5);
            b.doneCount = c.getInt(6);
            b.correctCount = c.getInt(7);
            b.recordCount = c.getInt(8);
            out.add(b);
        }
        c.close();
        return out;
    }

    public static long createBank(String name, String source) {
        ContentValues v = new ContentValues();
        v.put("name", name);
        v.put("source", source == null ? "" : source);
        v.put("created_at", System.currentTimeMillis());
        v.put("last_at", System.currentTimeMillis());
        return db().insert("banks", null, v);
    }

    public static void renameBank(long id, String name) {
        ContentValues v = new ContentValues();
        v.put("name", name);
        db().update("banks", v, "id=?", new String[]{String.valueOf(id)});
    }

    public static void touchBank(long id) {
        ContentValues v = new ContentValues();
        v.put("last_at", System.currentTimeMillis());
        db().update("banks", v, "id=?", new String[]{String.valueOf(id)});
    }

    public static void deleteBank(long id) {
        SQLiteDatabase d = db();
        String s = String.valueOf(id);
        // 先删除题目图片文件，再删数据
        List<Long> qids = questionIds(id);
        for (long qid : qids) {
            Question q = getQuestion(qid);
            if (q != null && q.imgPaths != null) {
                for (String rel : q.imgPaths) {
                    File f = imgFile(rel);
                    if (f != null && f.exists()) {
                        //noinspection ResultOfMethodCallIgnored
                        f.delete();
                    }
                }
            }
        }
        d.beginTransaction();
        try {
            d.delete("questions", "bank_id=?", new String[]{s});
            d.delete("records", "bank_id=?", new String[]{s});
            d.delete("wrongs", "bank_id=?", new String[]{s});
            d.delete("favs", "bank_id=?", new String[]{s});
            // 防御：清掉指向本库题目的收藏残留行（favs.bank_id 与题目归属不一致的场景）
            d.execSQL("DELETE FROM favs WHERE question_id NOT IN (SELECT id FROM questions)");
            d.delete("progress", "bank_id=?", new String[]{s});
            d.delete("exams", "bank_id=?", new String[]{s});
            d.delete("banks", "id=?", new String[]{s});
            d.setTransactionSuccessful();
        } finally {
            d.endTransaction();
        }
    }

    public static Bank getBank(long id) {
        for (Bank b : listBanks()) {
            if (b.id == id) return b;
        }
        return null;
    }

    // ==================== 题目 ====================

    public static void importQuestions(long bankId, java.util.List<ParsedQuestion> list) {
        SQLiteDatabase d = db();
        d.beginTransaction();
        try {
            int idx = 0;
            Cursor c = d.rawQuery("SELECT COALESCE(MAX(qindex), -1) + 1 FROM questions WHERE bank_id=?",
                    new String[]{String.valueOf(bankId)});
            if (c.moveToFirst()) idx = c.getInt(0);
            c.close();
            for (ParsedQuestion q : list) {
                ContentValues v = new ContentValues();
                v.put("bank_id", bankId);
                v.put("qindex", idx++);
                v.put("type", q.type);
                v.put("content", q.content);
                v.put("options", new JSONArray(judgeOptions(q.type, q.options)).toString());
                v.put("answer", q.answer);
                v.put("analysis", q.analysis);
                v.put("category", q.category);
                long rowId = d.insert("questions", null, v);
                saveImages(rowId, q);
            }
            d.setTransactionSuccessful();
        } finally {
            d.endTransaction();
        }
    }

    /** 保存题目图片到应用私有目录（仅 png/jpg/gif），返回相对路径 JSON */
    private static void saveImages(long rowId, ParsedQuestion q) {
        if (rowId <= 0 || q.images == null || q.images.isEmpty() || sCtx == null) return;
        JSONArray paths = new JSONArray();
        File dir = new File(sCtx.getFilesDir(), "imgs");
        if (!dir.exists() && !dir.mkdirs()) return;
        int n = 0;
        for (byte[] img : q.images) {
            String ext = imgExt(img);
            if (ext == null) continue;
            String name = "q" + rowId + "_" + (n++) + "." + ext;
            try {
                FileOutputStream fos = new FileOutputStream(new File(dir, name));
                fos.write(img);
                fos.close();
                paths.put("imgs/" + name);
            } catch (Exception ignored) {
            }
        }
        if (paths.length() > 0) {
            ContentValues uv = new ContentValues();
            uv.put("img_paths", paths.toString());
            db().update("questions", uv, "id=?", new String[]{String.valueOf(rowId)});
        }
    }

    /** 图片字节格式识别：返回扩展名，不支持的格式返回 null */
    static String imgExt(byte[] b) {
        if (b == null || b.length < 12) return null;
        if ((b[0] & 0xFF) == 0x89 && b[1] == 0x50 && b[2] == 0x4E && b[3] == 0x47) return "png";
        if ((b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8) return "jpg";
        if (b[0] == 0x47 && b[1] == 0x49 && b[2] == 0x46) return "gif";
        return null;
    }

    /** 图片文件（传相对路径，如 imgs/q1_0.png） */
    public static File imgFile(String rel) {
        if (sCtx == null || rel == null || rel.isEmpty()) return null;
        return new File(sCtx.getFilesDir(), rel);
    }

    public static Question getQuestion(long id) {
        Cursor c = db().query("questions", null, "id=?", new String[]{String.valueOf(id)}, null, null, null);
        Question q = null;
        if (c.moveToFirst()) q = readQuestion(c);
        c.close();
        return q;
    }

    static Question readQuestion(Cursor c) {
        Question q = new Question();
        q.id = c.getLong(c.getColumnIndexOrThrow("id"));
        q.bankId = c.getLong(c.getColumnIndexOrThrow("bank_id"));
        q.qindex = c.getInt(c.getColumnIndexOrThrow("qindex"));
        q.type = c.getInt(c.getColumnIndexOrThrow("type"));
        q.content = c.getString(c.getColumnIndexOrThrow("content"));
        q.options = parseOptions(c.getString(c.getColumnIndexOrThrow("options")));
        q.answer = c.getString(c.getColumnIndexOrThrow("answer"));
        q.analysis = c.getString(c.getColumnIndexOrThrow("analysis"));
        q.category = c.getString(c.getColumnIndexOrThrow("category"));
        q.flagged = c.getInt(c.getColumnIndexOrThrow("flagged")) == 1;
        q.imgPaths = parseOptions(c.getString(c.getColumnIndexOrThrow("img_paths")));
        q.options = judgeOptions(q.type, q.options);
        return q;
    }

    /**
     * 判断题兜底选项。
     *
     * <p>判断题的答案只有「正确 / 错误」，很多题库（含 JSON、纯文本）并不写选项，
     * 结果作答页只剩题干、没有任何可点的选项，看起来就是「判断题只有题干」。
     * 这里统一补成固定的 A 正确 / B 错误，答案字母 A / B 正好对应。</p>
     */
    public static java.util.List<String> judgeOptions(int type, java.util.List<String> opts) {
        if (type != com.tilianxing.quiz.core.QuestionType.JUDGE) return opts;
        if (opts != null && opts.size() >= 2) return opts;
        java.util.List<String> fixed = new java.util.ArrayList<>();
        fixed.add("正确");
        fixed.add("错误");
        return fixed;
    }

    static ArrayList<String> parseOptions(String json) {
        ArrayList<String> out = new ArrayList<>();
        if (json == null || json.isEmpty()) return out;
        try {
            JSONArray a = new JSONArray(json);
            for (int i = 0; i < a.length(); i++) out.add(a.getString(i));
        } catch (JSONException ignored) {
        }
        return out;
    }

    /** 全部题目 id（按题序） */
    public static List<Long> questionIds(long bankId) {
        List<Long> out = new ArrayList<>();
        Cursor c = db().rawQuery("SELECT id FROM questions WHERE bank_id=? ORDER BY qindex, id",
                new String[]{String.valueOf(bankId)});
        while (c.moveToNext()) out.add(c.getLong(0));
        c.close();
        return out;
    }

    /**
     * 按题型掩码 + 分类筛选题目 id。
     *
     * @param typeMask 7 位掩码（bit0=单选…bit6=看图），-1 表示不限
     * @param random   true=随机排序
     */
    public static List<Long> questionIdsByFilter(long bankId, int typeMask, String category, boolean random) {
        StringBuilder sql = new StringBuilder("SELECT id FROM questions WHERE bank_id=?");
        List<String> args = new ArrayList<>();
        args.add(String.valueOf(bankId));
        if (typeMask >= 0) {
            List<Integer> types = new ArrayList<>();
            for (int i = 0; i < QuestionType.COUNT; i++) {
                if ((typeMask & (1 << i)) != 0) types.add(i);
            }
            if (types.size() < QuestionType.COUNT) {
                StringBuilder in = new StringBuilder(" AND type IN (");
                for (int i = 0; i < types.size(); i++) {
                    if (i > 0) in.append(",");
                    in.append(types.get(i));
                }
                in.append(")");
                sql.append(in);
            }
        }
        if (category != null && !category.isEmpty()) {
            sql.append(" AND category=?");
            args.add(category);
        }
        sql.append(random ? " ORDER BY RANDOM()" : " ORDER BY qindex, id");
        List<Long> out = new ArrayList<>();
        Cursor c = db().rawQuery(sql.toString(), args.toArray(new String[0]));
        while (c.moveToNext()) out.add(c.getLong(0));
        c.close();
        return out;
    }

    /** 综合筛选（浏览/错题/收藏/标记/搜索共用） */
    public static List<Long> listIds(long bankId, int typeMask, String category,
                                     int wrongFilter, boolean favOnly, boolean flaggedOnly, String search) {
        StringBuilder sql = new StringBuilder("SELECT DISTINCT q.id FROM questions q");
        List<String> args = new ArrayList<>();
        if (wrongFilter >= 0) sql.append(" JOIN wrongs w ON w.question_id = q.id");
        if (favOnly) sql.append(" JOIN favs f ON f.question_id = q.id");
        sql.append(" WHERE 1=1");
        if (bankId > 0) {
            sql.append(" AND q.bank_id=?");
            args.add(String.valueOf(bankId));
        }
        if (typeMask >= 0) {
            List<Integer> types = new ArrayList<>();
            for (int i = 0; i < QuestionType.COUNT; i++) {
                if ((typeMask & (1 << i)) != 0) types.add(i);
            }
            if (types.size() < QuestionType.COUNT) {
                StringBuilder in = new StringBuilder(" AND q.type IN (");
                for (int i = 0; i < types.size(); i++) {
                    if (i > 0) in.append(",");
                    in.append(types.get(i));
                }
                in.append(")");
                sql.append(in);
            }
        }
        if (category != null && !category.isEmpty()) {
            sql.append(" AND q.category=?");
            args.add(category);
        }
        if (wrongFilter == 0) sql.append(" AND w.resolved=0");
        if (wrongFilter == 1) sql.append(" AND w.resolved=1");
        if (flaggedOnly) sql.append(" AND q.flagged=1");
        if (search != null && !search.trim().isEmpty()) {
            sql.append(" AND (q.content LIKE ? OR q.options LIKE ? OR q.analysis LIKE ? OR q.answer LIKE ?)");
            String kw = "%" + search.trim() + "%";
            args.add(kw);
            args.add(kw);
            args.add(kw);
            args.add(kw);
        }
        sql.append(" ORDER BY q.bank_id, q.qindex, q.id");
        List<Long> out = new ArrayList<>();
        Cursor c = db().rawQuery(sql.toString(), args.toArray(new String[0]));
        while (c.moveToNext()) out.add(c.getLong(0));
        c.close();
        return out;
    }

    public static int[] typeCounts(long bankId) {
        int[] out = new int[QuestionType.COUNT];
        Cursor c = db().rawQuery("SELECT type, COUNT(*) FROM questions WHERE bank_id=? GROUP BY type",
                new String[]{String.valueOf(bankId)});
        while (c.moveToNext()) {
            int t = c.getInt(0);
            if (t >= 0 && t < QuestionType.COUNT) out[t] = c.getInt(1);
        }
        c.close();
        return out;
    }

    /** 所有题库的题型统计：bankId → int[COUNT] */
    public static Map<Long, int[]> typeCountsMap() {
        Map<Long, int[]> map = new HashMap<>();
        Cursor c = db().rawQuery("SELECT bank_id, type, COUNT(*) FROM questions GROUP BY bank_id, type", null);
        while (c.moveToNext()) {
            long bid = c.getLong(0);
            int t = c.getInt(1);
            int n = c.getInt(2);
            if (t >= 0 && t < QuestionType.COUNT) {
                int[] arr = map.get(bid);
                if (arr == null) {
                    arr = new int[QuestionType.COUNT];
                    map.put(bid, arr);
                }
                arr[t] = n;
            }
        }
        c.close();
        return map;
    }

    public static List<String> categories(long bankId) {
        List<String> out = new ArrayList<>();
        Cursor c = db().rawQuery("SELECT DISTINCT category FROM questions WHERE bank_id=? AND category<>'' ORDER BY category",
                new String[]{String.valueOf(bankId)});
        while (c.moveToNext()) out.add(c.getString(0));
        c.close();
        return out;
    }

    public static void setFlag(long qid, boolean flag) {
        ContentValues v = new ContentValues();
        v.put("flagged", flag ? 1 : 0);
        db().update("questions", v, "id=?", new String[]{String.valueOf(qid)});
    }

    // ==================== 答题记录 ====================

    /** mode: 0=练习 1=考试 */
    public static void addRecord(long bankId, long qid, int mode, String userAnswer,
                                 boolean correct, boolean resolveWrongOnCorrect) {
        ContentValues v = new ContentValues();
        v.put("bank_id", bankId);
        v.put("question_id", qid);
        v.put("mode", mode);
        v.put("user_answer", userAnswer == null ? "" : userAnswer);
        v.put("correct", correct ? 1 : 0);
        v.put("answered_at", System.currentTimeMillis());
        db().insert("records", null, v);
        if (correct) {
            if (resolveWrongOnCorrect) resolveWrong(qid);
        } else {
            addWrong(bankId, qid);
        }
        touchBank(bankId);
    }

    /** 单题最近一次作答快照（重进练习时回填「已答」状态用） */
    public static final class LastAnswer {
        public String userAnswer = "";
        public boolean correct;
        public long at;
    }

    /** 取某题最近一次作答；没答过返回 null */
    public static LastAnswer lastAnswer(long qid) {
        Cursor c = db().rawQuery(
                "SELECT user_answer, correct, answered_at FROM records"
                        + " WHERE question_id=? ORDER BY answered_at DESC, id DESC LIMIT 1",
                new String[]{String.valueOf(qid)});
        LastAnswer a = null;
        if (c.moveToFirst()) {
            a = new LastAnswer();
            a.userAnswer = c.getString(0) == null ? "" : c.getString(0);
            a.correct = c.getInt(1) == 1;
            a.at = c.getLong(2);
        }
        c.close();
        return a;
    }

    /** 批量取多题最近一次作答（一次性回填，避免逐题查询） */
    public static Map<Long, LastAnswer> lastAnswers(Collection<Long> qids) {
        Map<Long, LastAnswer> out = new HashMap<>();
        if (qids == null || qids.isEmpty()) return out;
        List<Long> all = new ArrayList<>(qids);
        final int chunk = 700;
        for (int from = 0; from < all.size(); from += chunk) {
            int to = Math.min(all.size(), from + chunk);
            StringBuilder in = new StringBuilder();
            String[] args = new String[to - from];
            for (int i = from; i < to; i++) {
                if (in.length() > 0) in.append(',');
                in.append('?');
                args[i - from] = String.valueOf(all.get(i));
            }
            Cursor c = db().rawQuery(
                    "SELECT question_id, user_answer, correct, answered_at FROM records"
                            + " WHERE id IN (SELECT MAX(id) FROM records WHERE question_id IN ("
                            + in + ") GROUP BY question_id)", args);
            while (c.moveToNext()) {
                LastAnswer a = new LastAnswer();
                a.userAnswer = c.getString(1) == null ? "" : c.getString(1);
                a.correct = c.getInt(2) == 1;
                a.at = c.getLong(3);
                out.put(c.getLong(0), a);
            }
            c.close();
        }
        return out;
    }

    /** 修正题目的正确答案（题库纠错） */
    public static void updateAnswer(long qid, String answer) {
        ContentValues v = new ContentValues();
        v.put("answer", answer == null ? "" : answer.trim());
        db().update("questions", v, "id=?", new String[]{String.valueOf(qid)});
    }

    /** 调整题型（答案形态变化时，如单选改多选） */
    public static void updateType(long qid, int type) {
        ContentValues v = new ContentValues();
        v.put("type", type);
        db().update("questions", v, "id=?", new String[]{String.valueOf(qid)});
    }

    /** 编辑题目解析 */
    public static void updateAnalysis(long qid, String analysis) {
        ContentValues v = new ContentValues();
        v.put("analysis", analysis == null ? "" : analysis.trim());
        db().update("questions", v, "id=?", new String[]{String.valueOf(qid)});
    }

    /** 重做本题：清空该题全部作答记录与错题本条目 */
    public static void resetQuestion(long qid) {
        String s = String.valueOf(qid);
        db().delete("records", "question_id=?", new String[]{s});
        db().delete("wrongs", "question_id=?", new String[]{s});
    }

    /** 客观题才能按参考答案重判（简答/看图是自评，重判无意义） */
    static boolean rejudgeable(int type) {
        return type == QuestionType.SINGLE || type == QuestionType.MULTI
                || type == QuestionType.JUDGE || type == QuestionType.FILL
                || type == QuestionType.SORT;
    }

    /** 按题型判定一次作答 */
    static boolean judgeByType(int type, String userAnswer, String answer) {
        if (userAnswer == null || answer == null) return false;
        switch (type) {
            case QuestionType.MULTI:
                return AnswerUtil.matchMulti(userAnswer, answer);
            case QuestionType.JUDGE: {
                String u = AnswerUtil.normalizeJudge(userAnswer);
                String a = AnswerUtil.normalizeJudge(answer);
                return !u.isEmpty() && u.equals(a);
            }
            case QuestionType.FILL:
                return AnswerUtil.matchFill(userAnswer, answer);
            case QuestionType.SORT:
                return AnswerUtil.matchSort(userAnswer, answer);
            default:
                return AnswerUtil.matchSingle(userAnswer.trim(), answer.trim());
        }
    }

    /**
     * 正确答案被修改后，按新答案重判该题已有作答记录，并同步错题本。
     * 用户当时选的答案保持不变（选 C 还是 C），只是对错结论与统计随之变化。
     */
    public static void rejudgeQuestion(long qid) {
        Question q = getQuestion(qid);
        if (q == null || !rejudgeable(q.type)) return;
        List<Long> recIds = new ArrayList<>();
        List<String> recAnswers = new ArrayList<>();
        Cursor c = db().rawQuery("SELECT id, user_answer FROM records WHERE question_id=?",
                new String[]{String.valueOf(qid)});
        while (c.moveToNext()) {
            recIds.add(c.getLong(0));
            recAnswers.add(c.getString(1) == null ? "" : c.getString(1));
        }
        c.close();
        db().beginTransaction();
        try {
            for (int i = 0; i < recIds.size(); i++) {
                ContentValues v = new ContentValues();
                v.put("correct", judgeByType(q.type, recAnswers.get(i), q.answer) ? 1 : 0);
                db().update("records", v, "id=?", new String[]{String.valueOf(recIds.get(i))});
            }
            db().setTransactionSuccessful();
        } finally {
            db().endTransaction();
        }
        // 错题本跟着最新一次结论走
        int latest = lastStatus(qid);
        if (latest == 1) removeWrong(qid);
        else if (latest == 2) addWrong(q.bankId, qid);
    }

    public static long[] globalStats() {
        long[] out = {0, 0}; // total, correct
        Cursor c = db().rawQuery("SELECT COUNT(*), COALESCE(SUM(correct),0) FROM records", null);
        if (c.moveToFirst()) {
            out[0] = c.getLong(0);
            out[1] = c.getLong(1);
        }
        c.close();
        return out;
    }

    public static int todayCount() {
        long start = todayStart();
        Cursor c = db().rawQuery("SELECT COUNT(*) FROM records WHERE answered_at >= ?",
                new String[]{String.valueOf(start)});
        int n = 0;
        if (c.moveToFirst()) n = c.getInt(0);
        c.close();
        return n;
    }

    static long todayStart() {
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        return cal.getTimeInMillis();
    }

    /**
     * 学习天数：有过答题记录的自然日数量（按本地时区统计，不要求连续）。
     * <p>纯统计口径，不涉及任何打卡或中断判定。</p>
     */
    public static int activeDays() {
        // 把时间戳平移到本地时区后再按 86400000 取整，避免跨时区时天数错位
        long offset = Calendar.getInstance().getTimeZone().getOffset(System.currentTimeMillis());
        Cursor c = db().rawQuery(
                "SELECT COUNT(DISTINCT CAST((answered_at + ?) / 86400000 AS INTEGER)) FROM records",
                new String[]{String.valueOf(offset)});
        int n = 0;
        if (c.moveToFirst()) n = c.getInt(0);
        c.close();
        return n;
    }

    /** 近 7 日做题数（下标 0=今天 … 6=六天前） */
    public static int[] last7Days() {
        int[] out = new int[7];
        long now = System.currentTimeMillis();
        for (int i = 0; i < 7; i++) {
            long start = now - (long) i * 86400000L;
            start = start - (start % 86400000L) - (now % 86400000L) + now % 86400000L;
            // 简化：用当天零点
        }
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        for (int i = 0; i < 7; i++) {
            long start = cal.getTimeInMillis() - (long) i * 86400000L;
            long end = start + 86400000L;
            Cursor c = db().rawQuery("SELECT COUNT(*) FROM records WHERE answered_at >= ? AND answered_at < ?",
                    new String[]{String.valueOf(start), String.valueOf(end)});
            if (c.moveToFirst()) out[i] = c.getInt(0);
            c.close();
        }
        return out;
    }

    /** 各题型 [正确, 总数] */
    public static int[][] typeStats() {
        int[][] out = new int[QuestionType.COUNT][2];
        Cursor c = db().rawQuery(
                "SELECT q.type, COUNT(*), COALESCE(SUM(r.correct),0) FROM records r"
                        + " JOIN questions q ON q.id = r.question_id GROUP BY q.type", null);
        while (c.moveToNext()) {
            int t = c.getInt(0);
            if (t >= 0 && t < QuestionType.COUNT) {
                out[t][0] = c.getInt(1);
                out[t][1] = c.getInt(2);
            }
        }
        c.close();
        return out;
    }

    /** 最近一次作答状态：0 无 1 对 2 错 */
    public static int lastStatus(long qid) {
        Cursor c = db().rawQuery("SELECT correct FROM records WHERE question_id=? ORDER BY answered_at DESC LIMIT 1",
                new String[]{String.valueOf(qid)});
        int s = 0;
        if (c.moveToFirst()) s = c.getInt(0) == 1 ? 1 : 2;
        c.close();
        return s;
    }

    public static void clearRecords() {
        db().delete("records", null, null);
        db().execSQL("UPDATE progress SET last_qid = NULL");
    }

    // ==================== 错题 ====================

    public static void addWrong(long bankId, long qid) {
        ContentValues v = new ContentValues();
        v.put("bank_id", bankId);
        v.put("question_id", qid);
        v.put("wrong_count", 1);
        v.put("resolved", 0);
        v.put("updated_at", System.currentTimeMillis());
        db().insertWithOnConflict("wrongs", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public static void resolveWrong(long qid) {
        ContentValues v = new ContentValues();
        v.put("resolved", 1);
        v.put("updated_at", System.currentTimeMillis());
        db().update("wrongs", v, "question_id=?", new String[]{String.valueOf(qid)});
    }

    public static void removeWrong(long qid) {
        db().delete("wrongs", "question_id=?", new String[]{String.valueOf(qid)});
    }

    public static int wrongCount(long bankId, int resolvedFilter) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM wrongs WHERE 1=1");
        List<String> args = new ArrayList<>();
        if (bankId > 0) {
            sql.append(" AND bank_id=?");
            args.add(String.valueOf(bankId));
        }
        if (resolvedFilter == 0) sql.append(" AND resolved=0");
        if (resolvedFilter == 1) sql.append(" AND resolved=1");
        Cursor c = db().rawQuery(sql.toString(), args.toArray(new String[0]));
        int n = 0;
        if (c.moveToFirst()) n = c.getInt(0);
        c.close();
        return n;
    }

    public static List<Long> wrongIds(long bankId, int resolvedFilter) {
        StringBuilder sql = new StringBuilder("SELECT question_id FROM wrongs WHERE 1=1");
        List<String> args = new ArrayList<>();
        if (bankId > 0) {
            sql.append(" AND bank_id=?");
            args.add(String.valueOf(bankId));
        }
        if (resolvedFilter == 0) sql.append(" AND resolved=0");
        if (resolvedFilter == 1) sql.append(" AND resolved=1");
        sql.append(" ORDER BY updated_at DESC");
        List<Long> out = new ArrayList<>();
        Cursor c = db().rawQuery(sql.toString(), args.toArray(new String[0]));
        while (c.moveToNext()) out.add(c.getLong(0));
        c.close();
        return out;
    }

    public static void clearWrongs() {
        db().delete("wrongs", null, null);
    }

    // ==================== 收藏 ====================

    public static boolean toggleFav(long bankId, long qid) {
        SQLiteDatabase d = db();
        if (isFav(qid)) {
            d.delete("favs", "question_id=?", new String[]{String.valueOf(qid)});
            return false;
        }
        ContentValues v = new ContentValues();
        v.put("bank_id", bankId);
        v.put("question_id", qid);
        v.put("created_at", System.currentTimeMillis());
        d.insertWithOnConflict("favs", null, v, SQLiteDatabase.CONFLICT_REPLACE);
        return true;
    }

    public static boolean isFav(long qid) {
        Cursor c = db().rawQuery("SELECT 1 FROM favs WHERE question_id=? LIMIT 1",
                new String[]{String.valueOf(qid)});
        boolean r = c.moveToFirst();
        c.close();
        return r;
    }

    public static List<Long> favIds(long bankId) {
        String sql = bankId > 0
                ? "SELECT f.question_id FROM favs f JOIN questions q ON q.id=f.question_id"
                + " WHERE q.bank_id=? ORDER BY f.created_at DESC"
                : "SELECT f.question_id FROM favs f JOIN questions q ON q.id=f.question_id"
                + " ORDER BY f.created_at DESC";
        List<Long> out = new ArrayList<>();
        Cursor c = db().rawQuery(sql, bankId > 0 ? new String[]{String.valueOf(bankId)} : null);
        while (c.moveToNext()) out.add(c.getLong(0));
        c.close();
        return out;
    }

    public static int favCount() {
        Cursor c = db().rawQuery("SELECT COUNT(*) FROM favs", null);
        int n = 0;
        if (c.moveToFirst()) n = c.getInt(0);
        c.close();
        return n;
    }

    /** 按题目真实所属题库计数（与收藏列表口径一致；favs 表残留行自动过滤） */
    public static int favCount(long bankId) {
        String sql = bankId > 0
                ? "SELECT COUNT(*) FROM favs f JOIN questions q ON q.id=f.question_id WHERE q.bank_id=?"
                : "SELECT COUNT(*) FROM favs f JOIN questions q ON q.id=f.question_id";
        Cursor c = db().rawQuery(sql, bankId > 0 ? new String[]{String.valueOf(bankId)} : null);
        int n = 0;
        if (c.moveToFirst()) n = c.getInt(0);
        c.close();
        return n;
    }

    public static void clearFavs() {
        db().delete("favs", null, null);
    }

    // ==================== 顺序练习进度 ====================

    public static long getProgress(long bankId) {
        Cursor c = db().rawQuery("SELECT last_qid FROM progress WHERE bank_id=?",
                new String[]{String.valueOf(bankId)});
        long v = 0;
        if (c.moveToFirst()) v = c.getLong(0);
        c.close();
        return v;
    }

    public static void setProgress(long bankId, long lastQid) {
        ContentValues v = new ContentValues();
        v.put("bank_id", bankId);
        v.put("last_qid", lastQid);
        v.put("updated_at", System.currentTimeMillis());
        db().insertWithOnConflict("progress", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public static void resetProgress(long bankId) {
        db().delete("progress", "bank_id=?", new String[]{String.valueOf(bankId)});
    }

    /**
     * 重置某个题库的练习进度：顺序定位、作答记录、错题一并清除。
     * <p>
     * 只删 progress 表是不够的——首页的「已做 x 题 / 进度条」和练习中回填的答案
     * 都来自 records 表，所以旧实现点了"重置"看上去毫无变化。这里把该题库的
     * 记录一起清掉，题库题目与收藏保持不变。
     */
    public static void resetBankPractice(long bankId) {
        String id = String.valueOf(bankId);
        db().delete("progress", "bank_id=?", new String[]{id});
        db().delete("records", "bank_id=?", new String[]{id});
        db().delete("wrongs", "bank_id=?", new String[]{id});
    }

    // ==================== 考试 ====================

    public static long addExam(long bankId, String name, int total, int done, int correct,
                               double score, double full, int durationSec, List<Long> wrongIds,
                               int[][] typeDetail) {
        return addExam(bankId, name, total, done, correct, score, full, durationSec,
                wrongIds, typeDetail, null);
    }

    /**
     * 保存一场考试。
     *
     * @param snapshotJson 整份答题卡快照（见 {@link ExamItem}），供考试复盘还原每题的选项与作答；
     *                     传 null 时复盘页会退回「只有题目列表」的降级展示
     */
    public static long addExam(long bankId, String name, int total, int done, int correct,
                               double score, double full, int durationSec, List<Long> wrongIds,
                               int[][] typeDetail, String snapshotJson) {
        ContentValues v = new ContentValues();
        v.put("bank_id", bankId);
        v.put("name", name);
        v.put("total", total);
        v.put("done", done);
        v.put("correct", correct);
        v.put("score", score);
        v.put("full", full);
        v.put("duration", durationSec);
        v.put("finished_at", System.currentTimeMillis());
        v.put("wrong_ids", new JSONArray(wrongIds).toString());
        v.put("snapshot", snapshotJson == null ? "[]" : snapshotJson);
        JSONArray detail = new JSONArray();
        for (int t = 0; t < QuestionType.COUNT; t++) {
            JSONArray pair = new JSONArray();
            if (typeDetail != null && t < typeDetail.length && typeDetail[t] != null
                    && typeDetail[t].length >= 2) {
                pair.put(typeDetail[t][0]);
                pair.put(typeDetail[t][1]);
            } else {
                pair.put(0);
                pair.put(0);
            }
            detail.put(pair);
        }
        v.put("detail", detail.toString());
        return db().insert("exams", null, v);
    }

    public static List<ExamRecord> listExams(int limit) {
        List<ExamRecord> out = new ArrayList<>();
        Cursor c = db().rawQuery("SELECT e.id, e.bank_id, COALESCE(b.name,''), e.name, e.total, e.done,"
                + " e.correct, e.score, e.full, e.duration, e.finished_at, e.wrong_ids, e.detail,"
                + " e.snapshot FROM exams e LEFT JOIN banks b ON b.id = e.bank_id"
                + " ORDER BY e.finished_at DESC LIMIT ?", new String[]{String.valueOf(limit)});
        while (c.moveToNext()) out.add(readExam(c));
        c.close();
        return out;
    }

    public static ExamRecord getExam(long id) {
        Cursor c = db().rawQuery("SELECT e.id, e.bank_id, COALESCE(b.name,''), e.name, e.total, e.done,"
                + " e.correct, e.score, e.full, e.duration, e.finished_at, e.wrong_ids, e.detail,"
                + " e.snapshot FROM exams e LEFT JOIN banks b ON b.id = e.bank_id WHERE e.id=?",
                new String[]{String.valueOf(id)});
        ExamRecord r = null;
        if (c.moveToFirst()) r = readExam(c);
        c.close();
        return r;
    }

    static ExamRecord readExam(Cursor c) {
        ExamRecord e = new ExamRecord();
        e.id = c.getLong(0);
        e.bankId = c.getLong(1);
        e.bankName = c.getString(2);
        e.name = c.getString(3);
        e.total = c.getInt(4);
        e.done = c.getInt(5);
        e.correct = c.getInt(6);
        e.score = c.getDouble(7);
        e.full = c.getDouble(8);
        e.durationSec = c.getInt(9);
        e.finishedAt = c.getLong(10);
        try {
            JSONArray a = new JSONArray(c.getString(11));
            for (int i = 0; i < a.length(); i++) e.wrongIds.add(a.getLong(i));
        } catch (JSONException ignored) {
        }
        try {
            JSONArray d = new JSONArray(c.getString(12));
            for (int t = 0; t < QuestionType.COUNT && t < d.length(); t++) {
                JSONArray pair = d.optJSONArray(t);
                if (pair != null) {
                    e.typeDetail[t][0] = pair.optInt(0);
                    e.typeDetail[t][1] = pair.optInt(1);
                }
            }
        } catch (JSONException ignored) {
        }
        // 第 13 列：整份答题卡快照（第三版新增，旧记录为空数组）
        try {
            String snap = c.getString(13);
            if (snap != null && !snap.isEmpty()) {
                JSONArray s = new JSONArray(snap);
                for (int i = 0; i < s.length(); i++) {
                    JSONObject o = s.optJSONObject(i);
                    if (o == null) continue;
                    ExamItem it = new ExamItem();
                    it.qid = o.optLong("qid");
                    it.type = o.optInt("type");
                    it.content = o.optString("content", "");
                    it.correct = o.optString("correct", "");
                    it.userAnswer = o.optString("ans", "");
                    it.analysis = o.optString("analysis", "");
                    JSONArray opts = o.optJSONArray("opts");
                    if (opts != null) {
                        for (int k = 0; k < opts.length(); k++) it.options.add(opts.optString(k, ""));
                    }
                    e.items.add(it);
                }
            }
        } catch (Exception ignored) {
        }
        return e;
    }

    public static void clearExams() {
        db().delete("exams", null, null);
    }

    // ==================== 导出 ====================

    /** 导出题库为 xlsx 行（含表头） */
    public static List<String[]> exportRows(long bankId) {
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[]{"题型", "题目", "选项A", "选项B", "选项C", "选项D", "选项E", "选项F",
                "答案", "解析", "分类"});
        Cursor c = db().rawQuery(
                "SELECT content, type, options, answer, analysis, category FROM questions"
                        + " WHERE bank_id=? ORDER BY qindex, id", new String[]{String.valueOf(bankId)});
        while (c.moveToNext()) {
            String content = c.getString(0);
            int type = c.getInt(1);
            ArrayList<String> opts = parseOptions(c.getString(2));
            String answer = c.getString(3);
            String analysis = c.getString(4);
            String category = c.getString(5);
            String[] row = new String[11];
            row[0] = QuestionType.NAMES[type];
            row[1] = content;
            for (int i = 0; i < 6; i++) {
                row[2 + i] = i < opts.size() ? opts.get(i) : "";
            }
            row[8] = type == QuestionType.JUDGE ? AnswerUtil.judgeText(answer) : answer;
            row[9] = analysis == null ? "" : analysis;
            row[10] = category == null ? "" : category;
            rows.add(row);
        }
        c.close();
        return rows;
    }
}