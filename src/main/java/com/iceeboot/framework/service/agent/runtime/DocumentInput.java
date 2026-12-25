package com.iceeboot.framework.service.agent.runtime;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import org.apache.pdfbox.io.MemoryUsageSetting;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;

import javax.xml.XMLConstants;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 普通 PDF、DOCX 只提取正文，不渲染图片、不执行宏、不跟随外部引用。
 * @author CodeIcee
 */
final class DocumentInput {
    private static final int FILE_BYTES = 2 * 1024 * 1024;
    private static final int EXPANDED_BYTES = 8 * 1024 * 1024;
    private static final String WORD = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    private static final String STRICT_WORD = "http://purl.oclc.org/ooxml/wordprocessingml/main";

    /** 纯静态提取入口。 */
    private DocumentInput() {}

    /** 超限或不含可读文字时拒绝直读，不向模型传入截断的半份文档。 */
    static String text(String name, byte[] bytes) {
        if (bytes.length > FILE_BYTES) throw new IceeBootException(ResponseMessage.Agent.FILE_DOCUMENT_TOO_LARGE);
        String result;
        try {
            if (name.endsWith(".pdf")) result = pdf(bytes);
            else result = word(bytes);
        } catch (IceeBootException failure) {
            throw failure;
        } catch (IOException | XMLStreamException | RuntimeException failure) {
            throw new IceeBootException(ResponseMessage.Agent.FILE_DOCUMENT_INVALID);
        }
        if (result.isBlank()) throw new IceeBootException(ResponseMessage.Agent.FILE_DOCUMENT_INVALID);
        if (result.getBytes(StandardCharsets.UTF_8).length > AttachmentInput.TEXT_BYTES) {
            throw new IceeBootException(ResponseMessage.Agent.FILE_DOCUMENT_TOO_LARGE);
        }
        return result;
    }

    /** 仅加载内存中的非加密 PDF，限制页数、解析缓冲和字符数。 */
    private static String pdf(byte[] bytes) throws IOException {
        try (var document = PDDocument.load(new ByteArrayInputStream(bytes),
                MemoryUsageSetting.setupMainMemoryOnly(16 * 1024 * 1024))) {
            if (document.isEncrypted()) throw new IceeBootException(ResponseMessage.Agent.FILE_DOCUMENT_INVALID);
            if (document.getNumberOfPages() > 30) {
                throw new IceeBootException(ResponseMessage.Agent.FILE_DOCUMENT_TOO_LARGE);
            }
            return new BoundedTextStripper().getText(document);
        }
    }

    /**
     * PDFBox 会先收集单页字形，在排序和拼接整页之前就要限制数量。
     * @author CodeIcee
     */
    private static final class BoundedTextStripper extends PDFTextStripper {
        private long characters;

        /** 让 PDFBox 初始化字符编码表。 */
        BoundedTextStripper() throws IOException {
            super();
        }

        /** 在提取过程中累计字形长度，最终字节限制由统一入口检查。 */
        @Override
        protected void processTextPosition(TextPosition position) {
            characters += Math.max(1, position.getUnicode().length());
            if (characters > AttachmentInput.TEXT_BYTES) {
                throw new IceeBootException(ResponseMessage.Agent.FILE_DOCUMENT_TOO_LARGE);
            }
            super.processTextPosition(position);
        }
    }

    /** 逐项统计真实解压字节，只保留 Word 正文 XML，全过程不解压到文件系统。 */
    private static String word(byte[] bytes) throws IOException, XMLStreamException {
        int entries = 0;
        int total = 0;
        boolean contentTypes = false;
        var body = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        try (var archive = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = archive.getNextEntry()) != null) {
                if (++entries > 256) throw new IceeBootException(ResponseMessage.Agent.FILE_DOCUMENT_TOO_LARGE);
                String name = entry.getName();
                if ("[Content_Types].xml".equals(name)) contentTypes = true;
                boolean main = "word/document.xml".equals(name);
                if ((main && body.size() > 0) || "word/vbaProject.bin".equalsIgnoreCase(name)) {
                    throw new IceeBootException(ResponseMessage.Agent.FILE_DOCUMENT_INVALID);
                }
                int count;
                while ((count = archive.read(buffer)) != -1) {
                    total += count;
                    if (total > EXPANDED_BYTES) throw new IceeBootException(ResponseMessage.Agent.FILE_DOCUMENT_TOO_LARGE);
                    if (main) body.write(buffer, 0, count);
                }
            }
        }
        if (!contentTypes || body.size() == 0) throw new IceeBootException(ResponseMessage.Agent.FILE_DOCUMENT_INVALID);
        return readWordBody(body.toByteArray());
    }

    /** 仅解析 Word 正文的文字节点和分隔符，禁用 DTD 和外部实体。 */
    private static String readWordBody(byte[] bytes) throws XMLStreamException {
        var factory = XMLInputFactory.newDefaultFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        var reader = factory.createXMLStreamReader(new ByteArrayInputStream(bytes));
        var result = new StringBuilder();
        try {
            while (reader.hasNext()) {
                int event = reader.next();
                if (event == XMLStreamConstants.DTD || event == XMLStreamConstants.ENTITY_REFERENCE) {
                    throw new IceeBootException(ResponseMessage.Agent.FILE_DOCUMENT_INVALID);
                }
                if (event != XMLStreamConstants.START_ELEMENT && event != XMLStreamConstants.END_ELEMENT) continue;
                String namespace = reader.getNamespaceURI();
                if (!WORD.equals(namespace) && !STRICT_WORD.equals(namespace)) continue;
                String tag = reader.getLocalName();
                if (event == XMLStreamConstants.START_ELEMENT) {
                    if ("t".equals(tag)) result.append(reader.getElementText());
                    if ("tab".equals(tag)) result.append('\t');
                    if ("br".equals(tag)) result.append('\n');
                } else if ("p".equals(tag)) {
                    result.append('\n');
                }
                if (result.length() > AttachmentInput.TEXT_BYTES) {
                    throw new IceeBootException(ResponseMessage.Agent.FILE_DOCUMENT_TOO_LARGE);
                }
            }
            return result.toString();
        } finally {
            reader.close();
        }
    }
}
