package com.iceeboot.framework.service.agent.runtime;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.framework.model.agent.AgentFileContent;
import com.iceeboot.framework.model.agent.AgentSpec;
import com.iceeboot.framework.model.agent.PublishedAgent;
import io.agentscope.core.message.TextBlock;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 内存生成文档，验证直读、格式限制和沙箱兼容，不调用外部解析服务。
 * @author CodeIcee
 */
class DocumentInputTest {
    /** 建立页数、加密和正文均可控制的本地 PDF。 */
    private byte[] pdf(int pages, boolean encrypted, boolean withText) throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var document = new PDDocument()) {
            for (int index = 0; index < pages; index++) document.addPage(new PDPage());
            if (withText) {
                try (var content = new PDPageContentStream(document, document.getPage(0))) {
                    content.beginText();
                    content.setFont(PDType1Font.HELVETICA, 12);
                    content.newLineAtOffset(40, 600);
                    content.showText("Test document");
                    content.endText();
                }
            }
            if (encrypted) document.protect(new StandardProtectionPolicy("owner", "sample", new AccessPermission()));
            document.save(bytes);
            return bytes.toByteArray();
        }
    }

    /** 生成包含中文段落的标准 Word 文档。 */
    private byte[] word(String text) throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var document = new XWPFDocument()) {
            document.createParagraph().createRun().setText(text);
            document.write(bytes);
        }
        return bytes.toByteArray();
    }

    /** 自定义正文和附加包内容，验证解压上限和禁用文档实体。 */
    private byte[] archive(String xml, int extra) throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("[Content_Types].xml"));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("word/document.xml"));
            zip.write(xml.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("word/media/example"));
            zip.write(new byte[extra]);
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }

    /** 文本型 PDF 和 DOCX 在没有沙箱和视觉模型时直接作为文本块交给模型。 */
    @Test
    void readsBothDocumentFormatsWithoutSandbox() throws Exception {
        var release = mock(PublishedAgent.class);
        var pdf = new AgentFileContent("1", "report.PDF", pdf(1, false, true));
        var word = new AgentFileContent("2", "资料.docx", word("普通中文文档"));
        assertThat(((TextBlock) AttachmentInput.resolve(release, pdf)).getText()).contains("Test document");
        assertThat(((TextBlock) AttachmentInput.resolve(release, word)).getText()).contains("普通中文文档");
        verifyNoInteractions(release);
    }

    /** 加密文档、扫描版或无文字文档和超页数文件不允许直读。 */
    @Test
    void rejectsUnreadableOrTooManyPages() {
        assertThatThrownBy(() -> DocumentInput.text("a.pdf", pdf(1, true, true)))
                .hasMessage(ResponseMessage.Agent.FILE_DOCUMENT_INVALID);
        assertThatThrownBy(() -> DocumentInput.text("a.pdf", pdf(1, false, false)))
                .hasMessage(ResponseMessage.Agent.FILE_DOCUMENT_INVALID);
        assertThatThrownBy(() -> DocumentInput.text("a.pdf", pdf(31, false, true)))
                .hasMessage(ResponseMessage.Agent.FILE_DOCUMENT_TOO_LARGE);
        assertThatThrownBy(() -> DocumentInput.text("a.docx", new byte[2 * 1024 * 1024 + 1]))
                .hasMessage(ResponseMessage.Agent.FILE_DOCUMENT_TOO_LARGE);
    }

    /** 检查 UTF-8 字节数、解压体积和实体声明，限制不依赖压缩包元数据。 */
    @Test
    void enforcesWordLimitsAndRejectsDocumentTypes() {
        assertThatThrownBy(() -> DocumentInput.text("a.docx", word("文".repeat(23000))))
                .hasMessage(ResponseMessage.Agent.FILE_DOCUMENT_TOO_LARGE);
        assertThatThrownBy(() -> DocumentInput.text("a.docx", archive("document", 8 * 1024 * 1024)))
                .hasMessage(ResponseMessage.Agent.FILE_DOCUMENT_TOO_LARGE);
        var xml = "<!DOCTYPE document [<!ENTITY data 'hidden'>]>"
                + "<document xmlns='http://schemas.openxmlformats.org/wordprocessingml/2006/main'>"
                + "<p><t>&data;</t></p></document>";
        assertThatThrownBy(() -> DocumentInput.text("a.docx", archive(xml, 0)))
                .hasMessage(ResponseMessage.Agent.FILE_DOCUMENT_INVALID);
    }

    /** 不能提取正文时保留老版沙箱文件处理通道。 */
    @Test
    void stillStagesNonReadableFilesWithSandbox() throws Exception {
        var release = mock(PublishedAgent.class);
        var agent = mock(AgentSpec.class);
        when(release.agent()).thenReturn(agent);
        when(agent.sandboxEnabled()).thenReturn(true);
        var blank = new AgentFileContent("1", "blank.pdf", pdf(1, false, false));
        assertThat(AttachmentInput.resolve(release, blank)).isNull();
        when(agent.sandboxEnabled()).thenReturn(false);
        assertThatThrownBy(() -> AttachmentInput.resolve(release, blank))
                .hasMessage(ResponseMessage.Agent.FILE_DOCUMENT_INVALID);
    }
}
