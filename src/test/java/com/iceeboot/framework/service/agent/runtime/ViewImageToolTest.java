package com.iceeboot.framework.service.agent.runtime;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.framework.enums.agent.Protocol;
import com.iceeboot.framework.enums.agent.Provider;
import com.iceeboot.framework.model.agent.ModelConfig;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.*;
import io.agentscope.core.tool.ToolCallParam;
import io.agentscope.harness.agent.sandbox.*;
import org.apache.commons.codec.digest.DigestUtils;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 模拟当前会话的 E2B 文件传输接口，验证工作区限制和一次性图片展开。
 * @author CodeIcee
 */
class ViewImageToolTest {
    private final Sandbox sandbox = mock(Sandbox.class, withSettings().extraInterfaces(SandboxFileTransfer.class));
    private final ModelMedia media = new ModelMedia();
    private final ViewImageTool tool = new ViewImageTool(media);

    /** 无需云端连接，借助 SDK 运行上下文传递沙箱和工具编号。 */
    private ToolResultBlock call(String id, String path) {
        var context = RuntimeContext.builder().userId("1").sessionId("s").runId("run").build();
        context.put(SandboxAcquireResult.class, SandboxAcquireResult.selfManaged(sandbox));
        Map<String, Object> input = Map.of("path", path);
        var block = ToolUseBlock.builder().id(id).name("view_image").input(input).build();
        var param = ToolCallParam.builder().input(input).toolUseBlock(block).runtimeContext(context).build();
        return tool.callAsync(param).block();
    }

    /** 构造只在模型视觉能力上有区别的两条连接。 */
    private ModelConfig model(boolean vision) {
        return new ModelConfig(1L, "测试", Provider.GPT, Protocol.OPENAI_CHAT, "https://example.invalid",
                null, "test", 32768, true, null, null, null, vision);
    }

    /** 工具结果与落库消息只有文本，下一次模型请求副本中可以查看图片，非视觉备用连接不能接收图片。 */
    @Test
    void injectsOnlyMatchingToolResultUntilConsumed() throws Exception {
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(5, 3, BufferedImage.TYPE_INT_RGB), "jpeg", bytes);
        var jpeg = bytes.toByteArray();
        when(sandbox.exec(any(), contains("/home/user/workspace/output.jpg"), eq(15)))
                .thenReturn(new ExecResult(0, DigestUtils.sha256Hex(jpeg) + "  -\n", "", false));
        when(((SandboxFileTransfer) sandbox).downloadFile("/home/user/workspace/output.jpg")).thenReturn(jpeg);
        var result = call("view", "output.jpg");
        assertThat(result.getState()).isEqualTo(ToolResultState.SUCCESS);
        assertThat(result.getOutput()).allMatch(TextBlock.class::isInstance);
        var input = List.<Msg>of(new ToolResultMessage(result));
        assertThat(media.forModel(input, "", model(true), true)).isSameAs(input);
        assertThatThrownBy(() -> media.forModel(input, "", model(false), false))
                .hasMessage(ResponseMessage.Agent.FILE_VISION_REQUIRED);
        var request = media.forModel(input, "", model(true), false);
        assertThat(request).hasSize(2);
        assertThat(request.getLast().getContent()).anyMatch(ImageBlock.class::isInstance);
        assertThat(input).hasSize(1);
        media.consumed();
        assertThat(media.forModel(input, "", model(true), false)).isSameAs(input);
    }

    /** 相对路径穿越、其他目录的绝对路径和非图片不触发任何沙箱操作。 */
    @Test
    void rejectsUntrustedPathsBeforeSandboxRead() {
        for (String path : List.of("../output.png", "/tmp/image.png", "a/b/../image.png", "x.txt", "x\n.png")) {
            assertThat(call("invalid", path).getState()).isEqualTo(ToolResultState.ERROR);
        }
        verifyNoInteractions(sandbox);
    }

    /** 沙箱拒绝读取和文件在校验后变更时，禁止交付图片或把服务端错误详情带入工具输出。 */
    @Test
    void refusesLinkOrChangedFile() throws Exception {
        when(sandbox.exec(any(), anyString(), anyInt())).thenReturn(new ExecResult(1, "", "private", false),
                new ExecResult(0, "a".repeat(64) + "  -", "", false));
        assertThat(call("link", "link.png").getState()).isEqualTo(ToolResultState.ERROR);
        verify((SandboxFileTransfer) sandbox, never()).downloadFile(anyString());
        when(((SandboxFileTransfer) sandbox).downloadFile(anyString())).thenReturn(new byte[] {1, 2, 3});
        assertThat(call("changed", "other.png").getState()).isEqualTo(ToolResultState.ERROR);
    }
}
