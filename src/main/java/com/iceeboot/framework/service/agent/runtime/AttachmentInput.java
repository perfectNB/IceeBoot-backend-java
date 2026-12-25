package com.iceeboot.framework.service.agent.runtime;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.model.agent.AgentFileContent;
import com.iceeboot.framework.model.agent.PublishedAgent;
import io.agentscope.core.message.Base64Source;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.ImageBlock;
import io.agentscope.core.message.TextBlock;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;

/**
 * 只把可直接阅读的附件转换为模型输入。其他文件仍由已获授权的沙箱处理。
 * @author CodeIcee
 */
public final class AttachmentInput {
    static final int IMAGE_BYTES = 5 * 1024 * 1024;
    static final int TEXT_BYTES = 64 * 1024;

    /** 纯静态工具。 */
    private AttachmentInput() {}

    /** 无沙箱的会话在上传时就反馈不可读取的文件，执行时再按发布快照核验。 */
    public static void validateUpload(PublishedAgent release, String name, byte[] bytes) {
        if (!release.agent().sandboxEnabled()) {
            directContent(release, name, bytes);
        }
    }

    /** 沙箱兼容原有二进制附件、长文本和非视觉模型，避免误将其内容交给模型。 */
    static ContentBlock resolve(PublishedAgent release, AgentFileContent file) {
        try {
            return directContent(release, file.name(), file.content());
        } catch (IceeBootException failure) {
            if (release.agent().sandboxEnabled()) return null;
            throw failure;
        }
    }

    /** 模型直接接收短文本、普通文档正文，以及声明视觉能力后可识别的图片。 */
    private static ContentBlock directContent(PublishedAgent release, String name, byte[] bytes) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".txt") || lower.endsWith(".md") || lower.endsWith(".markdown")) {
            if (bytes.length > TEXT_BYTES) throw new IceeBootException(ResponseMessage.Agent.FILE_TEXT_INVALID);
            try {
                String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
                if (text.indexOf('\0') >= 0) throw new IceeBootException(ResponseMessage.Agent.FILE_TEXT_INVALID);
                return TextBlock.builder().text(text).build();
            } catch (CharacterCodingException failure) {
                throw new IceeBootException(ResponseMessage.Agent.FILE_TEXT_INVALID);
            }
        }
        if (lower.endsWith(".pdf") || lower.endsWith(".docx")) {
            return TextBlock.builder().text(DocumentInput.text(lower, bytes)).build();
        }
        if (!imageName(lower)) throw new IceeBootException(ResponseMessage.Agent.FILE_REQUIRES_SANDBOX);
        if (!release.model().visionEnabled()) throw new IceeBootException(ResponseMessage.Agent.FILE_VISION_REQUIRED);
        return image(lower, bytes);
    }

    /** 只接受静态图片常用后缀，实际编码还需要与扩展名匹配。 */
    static boolean imageName(String lower) {
        return lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png");
    }

    /** 先读取尺寸再解码，用内存流避免在服务节点落盘。 */
    static ImageBlock image(String name, byte[] bytes) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (!imageName(lower) || bytes.length == 0 || bytes.length > IMAGE_BYTES) {
            throw new IceeBootException(ResponseMessage.Agent.FILE_IMAGE_INVALID);
        }
        String format = "jpeg";
        if (lower.endsWith(".png")) format = "png";
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var reader = ImageIO.getImageReadersByFormatName(format).next();
            try {
                reader.setInput(input, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width <= 0 || height <= 0 || (long) width * height > 16_000_000L) {
                    throw new IceeBootException(ResponseMessage.Agent.FILE_IMAGE_INVALID);
                }
                reader.read(0).flush();
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException failure) {
            throw new IceeBootException(ResponseMessage.Agent.FILE_IMAGE_INVALID);
        }
        var source = Base64Source.builder().mediaType("image/" + format)
                .data(Base64.getEncoder().encodeToString(bytes)).build();
        return ImageBlock.builder().source(source).build();
    }
}
