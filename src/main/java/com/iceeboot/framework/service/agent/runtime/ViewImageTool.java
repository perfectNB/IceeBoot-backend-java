package com.iceeboot.framework.service.agent.runtime;

import com.iceeboot.common.constant.ResponseMessage;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.tool.ToolBase;
import io.agentscope.core.tool.ToolCallParam;
import io.agentscope.harness.agent.sandbox.SandboxAcquireResult;
import io.agentscope.harness.agent.sandbox.SandboxFileTransfer;
import org.apache.commons.codec.digest.DigestUtils;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 只读取本次 Harness 持有的沙箱图片。向工具事件返回文字，图片只发给下一次模型请求。
 * @author CodeIcee
 */
final class ViewImageTool extends ToolBase {
    private static final Path WORKSPACE = Path.of("/home/user/workspace");
    private final ModelMedia media;

    /** 参数只接受工作区内的一张图片，模型不提供服务地址和凭证。 */
    ViewImageTool(ModelMedia media) {
        super(ToolBase.builder().name("view_image").description("查看沙箱工作区内的 PNG、JPEG 图片，例如 outputs/chart.png。每张最多 5 MiB。")
                .inputSchema(Map.of("type", "object", "properties", Map.of(
                        "path", Map.of("type", "string", "minLength", 1, "maxLength", 512)),
                        "required", List.of("path"), "additionalProperties", false))
                .readOnly(true).concurrencySafe(false));
        this.media = media;
    }

    /** 拒绝越界、符号链接和校验期间被替换的文件，仅以二进制接口下载图片。 */
    @Override
    public Mono<ToolResultBlock> callAsync(ToolCallParam param) {
        return Mono.fromCallable(() -> {
            SchemaSupport.validate(getParameters(), param.getInput());
            String path = (String) param.getInput().get("path");
            Path file = WORKSPACE.resolve(path);
            if (path.contains("\\") || path.chars().anyMatch(Character::isISOControl)
                    || !file.startsWith(WORKSPACE) || !file.equals(file.normalize())
                    || !AttachmentInput.imageName(path.toLowerCase(Locale.ROOT))) {
                return ToolResultBlock.error(ResponseMessage.Agent.SANDBOX_IMAGE_INVALID);
            }
            var context = param.getRuntimeContext();
            var lease = context.get(SandboxAcquireResult.class);
            if (lease == null || !(lease.getSandbox() instanceof SandboxFileTransfer transfer)) {
                return ToolResultBlock.error(ResponseMessage.Agent.SANDBOX_IMAGE_INVALID);
            }
            // 在沙箱内按已打开的文件描述符核对路径、尺寸、摘要。路径始终是带引号的数据。
            String check = "file=" + ConfiguredTool.shellQuote(file.toString())
                    + " && test -f \"$file\" && exec 3< \"$file\""
                    + " && test \"$(readlink /proc/$$/fd/3)\" = \"$file\""
                    + " && test \"$(stat -Lc %s /proc/$$/fd/3)\" -le " + AttachmentInput.IMAGE_BYTES
                    + " && sha256sum <&3";
            var result = lease.getSandbox().exec(context, check, 15);
            if (!result.ok() || result.truncated() || !result.stdout().strip().matches("[0-9a-f]{64}\\s+-")) {
                return ToolResultBlock.error(ResponseMessage.Agent.SANDBOX_IMAGE_INVALID);
            }
            byte[] bytes = transfer.downloadFile(file.toString());
            if (!result.stdout().startsWith(DigestUtils.sha256Hex(bytes))) {
                return ToolResultBlock.error(ResponseMessage.Agent.SANDBOX_IMAGE_INVALID);
            }
            media.remember(param.getToolUseBlock().getId(), path, AttachmentInput.image(path, bytes));
            return ToolResultBlock.text("图片已读取，下一次模型请求可见。").withState(ToolResultState.SUCCESS);
        }).subscribeOn(Schedulers.boundedElastic())
                .onErrorReturn(ToolResultBlock.error(ResponseMessage.Agent.SANDBOX_IMAGE_INVALID))
                .map(result -> result.withIdAndName(param.getToolUseBlock().getId(), getName()));
    }
}
