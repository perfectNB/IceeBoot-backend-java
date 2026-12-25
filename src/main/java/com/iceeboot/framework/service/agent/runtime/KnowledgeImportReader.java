package com.iceeboot.framework.service.agent.runtime;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.dto.create.agent.AgentKnowledgeDocumentDTO;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.poifs.filesystem.POIFSFileSystem;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipInputStream;

/** 提取文档正文，不持久化原始文件，不计算公式、不执行宏。
 * @author CodeIcee
 */
public final class KnowledgeImportReader {
    public static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final Set<String> TEXT = Set.of("txt", "md", "markdown", "csv");

    /** 静态解析工具不持有跨请求状态。 */
    private KnowledgeImportReader() {}

    /** 文本与 CSV 以 UTF-8 原样保留，PDF 和 DOCX 沿用对话附件的解析限制。 */
    public static AgentKnowledgeDocumentDTO parse(String name, byte[] bytes) {
        if (name == null || name.length() > 160 || name.contains("/") || name.contains("\\")
                || bytes == null || bytes.length == 0 || bytes.length > MAX_BYTES) {
            throw new IceeBootException(ResponseMessage.Agent.KNOWLEDGE_FILE_INVALID);
        }
        String lower = name.toLowerCase(Locale.ROOT);
        String extension = lower.substring(lower.lastIndexOf('.') + 1);
        String body;
        if (TEXT.contains(extension)) {
            try {
                body = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            } catch (IOException malformed) {
                throw new IceeBootException(ResponseMessage.Agent.KNOWLEDGE_FILE_INVALID);
            }
            if (body.startsWith("\uFEFF")) body = body.substring(1);
        } else if (extension.equals("pdf") || extension.equals("docx")) {
            body = DocumentInput.text(lower, bytes);
        } else if (extension.equals("xls") || extension.equals("xlsx")) {
            try (Workbook workbook = openWorkbook(bytes, extension)) {
                body = spreadsheet(workbook);
            } catch (IOException | RuntimeException invalid) {
                throw new IceeBootException(ResponseMessage.Agent.KNOWLEDGE_SHEET_INVALID);
            }
        } else {
            throw new IceeBootException(ResponseMessage.Agent.KNOWLEDGE_FILE_INVALID);
        }
        var input = new AgentKnowledgeDocumentDTO();
        input.setName(name);
        input.setContent(body.replace("\r\n", "\n"));
        return input;
    }

    /** 先限制 XLSX 解压总量和文件数，拒绝宏和嵌入的二进制对象。 */
    private static Workbook openWorkbook(byte[] bytes, String extension) throws IOException {
        if (extension.equals("xls")) {
            try (var system = new POIFSFileSystem(new ByteArrayInputStream(bytes))) {
                if (system.getRoot().hasEntry("_VBA_PROJECT_CUR")) {
                    throw new IceeBootException(ResponseMessage.Agent.KNOWLEDGE_SHEET_INVALID);
                }
                return new HSSFWorkbook(system, false);
            }
        }
        try (var archive = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            int entries = 0;
            int total = 0;
            byte[] buffer = new byte[8192];
            var entry = archive.getNextEntry();
            while (entry != null) {
                if (++entries > 256 || entry.getName().toLowerCase(Locale.ROOT).endsWith(".bin")) {
                    throw new IceeBootException(ResponseMessage.Agent.KNOWLEDGE_SHEET_INVALID);
                }
                int count;
                while ((count = archive.read(buffer)) != -1) {
                    total += count;
                    if (total > 8 * 1024 * 1024) throw new IceeBootException(ResponseMessage.Agent.KNOWLEDGE_SHEET_INVALID);
                }
                entry = archive.getNextEntry();
            }
        }
        return new XSSFWorkbook(new ByteArrayInputStream(bytes));
    }

    /** 只取可见工作表与可见行列，公式仅取文件里的缓存值。 */
    private static String spreadsheet(Workbook workbook) {
        if (workbook.getNumberOfSheets() > 32) throw new IceeBootException(ResponseMessage.Agent.KNOWLEDGE_SHEET_INVALID);
        var formatter = new DataFormatter(Locale.CHINA);
        formatter.setUseCachedValuesForFormulaCells(true);
        var output = new StringBuilder();
        int cells = 0;
        for (int index = 0; index < workbook.getNumberOfSheets(); index++) {
            if (workbook.isSheetHidden(index) || workbook.isSheetVeryHidden(index)) continue;
            var sheet = workbook.getSheetAt(index);
            boolean heading = false;
            for (var row : sheet) {
                if (row.getZeroHeight()) continue;
                boolean started = false;
                for (var cell : row) {
                    if (++cells > 50000) throw new IceeBootException(ResponseMessage.Agent.KNOWLEDGE_SHEET_INVALID);
                    if (sheet.isColumnHidden(cell.getColumnIndex())) continue;
                    String value = formatter.formatCellValue(cell);
                    if (value.isBlank()) continue;
                    if (!heading) {
                        output.append("【").append(sheet.getSheetName()).append("】\n");
                        heading = true;
                    }
                    if (started) output.append('\t');
                    output.append(value);
                    started = true;
                    if (output.length() > 200000) throw new IceeBootException(ResponseMessage.Agent.KNOWLEDGE_SHEET_INVALID);
                }
                if (started) output.append('\n');
            }
        }
        return output.toString();
    }
}
