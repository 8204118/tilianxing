/*
 * 题练星（TiLianXing）— 完全离线的本地题库刷题应用
 * 源码说明、题库格式与构建方式见仓库根目录 README.md
 */

package com.tilianxing.quiz.core;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * JSON 题库解析测试。
 *
 * <p>覆盖：模板标准写法、答案用选项原文、判断题各种答案写法、
 * 顶层对象带题库名、非法题目跳过与提示。</p>
 *
 * <p>使用 Robolectric 运行，以取得 Android 内置的 org.json 实现。</p>
 */
@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE)
public class JsonParserTest {

    private static final String TEMPLATE_LIKE =
            "[\n" +
                    "  {\"stem\": \"OSI 参考模型共分为几层？\", \"type\": \"单选题\",\n" +
                    "   \"options\": [\"4层\", \"5层\", \"6层\", \"7层\"], \"answer\": [\"D\"]},\n" +
                    "  {\"stem\": \"下列属于传输层协议的有？\", \"type\": \"多选题\",\n" +
                    "   \"options\": [\"IP\", \"TCP\", \"UDP\", \"ICMP\"], \"answer\": [\"B\", \"C\"]},\n" +
                    "  {\"stem\": \"UDP 是面向连接的协议。\", \"type\": \"判断题\", \"answer\": [\"错误\"]}\n" +
                    "]";

    @Test
    public void parseTemplate() throws IOException {
        ParseResult r = JsonParser.parse(TEMPLATE_LIKE);
        assertEquals(3, r.questions.size());
        assertEquals(0, r.warnings.size());

        ParsedQuestion single = r.questions.get(0);
        assertEquals(QuestionType.SINGLE, single.type);
        assertEquals("D", single.answer);
        assertEquals(4, single.options.size());

        ParsedQuestion multi = r.questions.get(1);
        assertEquals(QuestionType.MULTI, multi.type);
        assertEquals("BC", multi.answer);

        ParsedQuestion judge = r.questions.get(2);
        assertEquals(QuestionType.JUDGE, judge.type);
        assertEquals("B", judge.answer);
        assertEquals("正确", judge.options.get(0));
        assertEquals("错误", judge.options.get(1));
    }

    /** 答案给的是选项原文（很多题库工具导出的是这种） */
    @Test
    public void answerAsOptionText() throws IOException {
        String json = "[{\"stem\": \"红灯误出发防护功能在哪个模式下不可用？\", \"type\": \"单选题\"," +
                "\"options\": [\"FAM模式\", \"AM模式\", \"CM模式\", \"RM模式\"], \"answer\": [\"CM模式\"]}]";
        ParseResult r = JsonParser.parse(json);
        assertEquals(1, r.questions.size());
        assertEquals("C", r.questions.get(0).answer);
    }

    /** 判断题答案支持 对/错、A/B、√/×、T/F、true/false */
    @Test
    public void judgeAnswerVariants() throws IOException {
        String[] answers = {"对", "A", "√", "T", "true", "正确"};
        for (String a : answers) {
            String json = "[{\"stem\": \"判断题干\", \"type\": \"判断题\", \"answer\": [\"" + a + "\"]}]";
            ParseResult r = JsonParser.parse(json);
            assertEquals("答案 " + a + " 应识别为正确", "A", r.questions.get(0).answer);
        }
        String[] wrong = {"错", "B", "×", "F", "false", "错误"};
        for (String a : wrong) {
            String json = "[{\"stem\": \"判断题干\", \"type\": \"判断题\", \"answer\": [\"" + a + "\"]}]";
            ParseResult r = JsonParser.parse(json);
            assertEquals("答案 " + a + " 应识别为错误", "B", r.questions.get(0).answer);
        }
    }

    /** 顶层对象带 name + questions，题库名应被识别 */
    @Test
    public void objectWithBankName() throws IOException {
        String json = "{\"name\": \"城轨信号题库\", \"questions\": [" +
                "{\"stem\": \"题干一\", \"type\": \"单选题\", \"options\": [\"甲\", \"乙\"], \"answer\": [\"A\"]}]}";
        ParseResult r = JsonParser.parse(json);
        assertEquals("城轨信号题库", r.bankName);
        assertEquals(1, r.questions.size());
    }

    /** 单选题给多个答案时自动升级为多选，并写入提示 */
    @Test
    public void singleWithMultiAnswersBecomesMulti() throws IOException {
        String json = "[{\"stem\": \"题干\", \"type\": \"单选题\", " +
                "\"options\": [\"甲\", \"乙\", \"丙\"], \"answer\": [\"A\", \"C\"]}]";
        ParseResult r = JsonParser.parse(json);
        assertEquals(QuestionType.MULTI, r.questions.get(0).type);
        assertEquals("AC", r.questions.get(0).answer);
        assertTrue(r.infos.toString().contains("多选题"));
    }

    /** 缺题干、选项不足、题型不支持的题应被跳过并给出原因 */
    @Test
    public void invalidQuestionsAreSkippedWithWarnings() throws IOException {
        String json = "[" +
                "{\"stem\": \"\", \"type\": \"单选题\", \"options\": [\"甲\", \"乙\"], \"answer\": [\"A\"]}," +
                "{\"stem\": \"只有两个选项之外的情况\", \"type\": \"单选题\", \"options\": [\"甲\"], \"answer\": [\"A\"]}," +
                "{\"stem\": \"填空题干\", \"type\": \"填空题\", \"answer\": [\"32\"]}" +
                "]";
        ParseResult r = JsonParser.parse(json);
        assertEquals(0, r.questions.size());
        String all = r.warnings.toString();
        assertTrue(all, all.contains("缺少题干"));
        assertTrue(all, all.contains("选项不足"));
        assertTrue(all, all.contains("支持范围"));
    }

    /** 文件读取：带 BOM 的 UTF-8 也要能解析（Windows 记事本风格） */
    @Test
    public void parseFileWithBom() throws IOException {
        File f = File.createTempFile("json_test", ".json");
        try (OutputStreamWriter w = new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8)) {
            w.write('\uFEFF');
            w.write(TEMPLATE_LIKE);
        }
        ParseResult r = new JsonParser().parse(f);
        assertNotNull(r);
        assertEquals(3, r.questions.size());
        f.delete();
    }

    /** 格式错误时应抛出可读的异常，而不是崩溃 */
    @Test
    public void brokenJsonGivesReadableError() {
        try {
            JsonParser.parse("[{\"stem\": \"题干\", }]");
            throw new AssertionError("应当抛出 IOException");
        } catch (IOException e) {
            assertTrue(e.getMessage().contains("JSON"));
        }
    }
}
