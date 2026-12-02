/*
 * 题练星（TiLianXing）— 完全离线的本地题库刷题应用
 * 源码说明、题库格式与构建方式见仓库根目录 README.md
 */

package com.tilianxing.quiz.core;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.zip.ZipFile;

/**
 * 题库解析入口：按扩展名 + 文件内容自动分派到具体解析器。
 *
 * <p>支持格式：</p>
 * <ul>
 *   <li>.json —— 单选题 / 多选题 / 判断题（见 {@link JsonParser}）</li>
 *   <li>.xlsx —— Excel 表格（题型, 题目, 选项A-F, 答案, 解析, 分类）</li>
 *   <li>.docx —— Word 表格，可在单元格内贴图（看图题）</li>
 *   <li>.csv  —— 逗号分隔文本</li>
 *   <li>.txt  —— 纯文本（多种常见题库排版，见 {@link TxtParser}）</li>
 * </ul>
 */
public final class SmartParser {

    private SmartParser() {}

    public static ParseResult parse(File f, String fileName) throws IOException {
        if (!f.exists() || f.length() == 0) {
            throw new IOException("文件为空或不存在");
        }
        String lower = fileName == null ? "" : fileName.toLowerCase();
        if (lower.endsWith(".xls")) {
            throw new IOException("暂不支持旧版 .xls，请在 Excel 中另存为 .xlsx 后导入");
        }
        if (lower.endsWith(".doc")) {
            throw new IOException("暂不支持旧版 .doc，请在 Word 中另存为 .docx 后导入");
        }
        if (lower.endsWith(".pdf")) {
            throw new IOException("暂不支持 PDF，请导出为 xlsx / docx / json / txt 后导入");
        }
        if (lower.endsWith(".json")) return new JsonParser().parse(f);
        if (lower.endsWith(".xlsx")) return new XlsxParser().parse(f);
        if (lower.endsWith(".docx")) return new DocxParser().parse(f);
        if (lower.endsWith(".csv")) return new CsvParser().parse(f);
        if (lower.endsWith(".txt") || lower.endsWith(".text")) {
            // 有些题库虽然叫 .txt，内容其实是 JSON，按内容再判断一次
            if (looksLikeJson(f)) return new JsonParser().parse(f);
            return new TxtParser().parse(f);
        }

        // 无扩展名 / 未知扩展名：按内容识别
        if (isZip(f)) {
            ZipFile zip = new ZipFile(f);
            try {
                if (zip.getEntry("xl/workbook.xml") != null) return new XlsxParser().parse(f);
                if (zip.getEntry("word/document.xml") != null) return new DocxParser().parse(f);
            } finally {
                zip.close();
            }
            throw new IOException("不支持的压缩文档格式（仅支持 xlsx / docx）");
        }
        if (looksLikeJson(f)) return new JsonParser().parse(f);
        return new TxtParser().parse(f);
    }

    /** 内容嗅探：跳过 BOM 与空白后，首个字符是 { 或 [ 即视为 JSON */
    private static boolean looksLikeJson(File f) {
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(f, "r");
            int limit = (int) Math.min(64, raf.length());
            for (int i = 0; i < limit; i++) {
                int b = raf.read();
                if (b < 0) return false;
                if (b == 0xEF || b == 0xBB || b == 0xBF) continue; // UTF-8 BOM
                if (b == ' ' || b == '\r' || b == '\n' || b == '\t') continue;
                return b == '{' || b == '[';
            }
            return false;
        } catch (IOException e) {
            return false;
        } finally {
            if (raf != null) {
                try {
                    raf.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    private static boolean isZip(File f) {
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(f, "r");
            return raf.read() == 'P' && raf.read() == 'K';
        } catch (IOException e) {
            return false;
        } finally {
            if (raf != null) {
                try {
                    raf.close();
                } catch (IOException ignored) {
                }
            }
        }
    }
}
