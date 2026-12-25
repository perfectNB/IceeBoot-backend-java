package com.iceeboot.framework.agent;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.framework.enums.agent.CapabilityKind;
import com.iceeboot.framework.enums.agent.Protocol;
import com.iceeboot.framework.enums.agent.Provider;
import com.iceeboot.framework.model.agent.*;
import com.iceeboot.framework.service.agent.AgentClient;
import com.iceeboot.framework.service.agent.impl.AgentExecutionServiceImpl;
import com.iceeboot.framework.service.agent.runtime.*;
import com.iceeboot.framework.service.agent.security.AgentJobAccess;
import com.iceeboot.framework.service.system.ISysUserService;
import io.agentscope.core.message.*;
import io.agentscope.core.model.GenerateOptions;
import jakarta.validation.Validation;
import org.junit.jupiter.api.*;
import org.springframework.test.util.ReflectionTestUtils;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

import static com.iceeboot.framework.agent.HarnessExecutionTest.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 使用真实 Harness、文件服务和数据库，验证模型连接发布、授权、输入临时展开与会话隔离。
 * @author CodeIcee
 */
class AgentMediaTest {
    private AgentFixture fixture;
    private AgentModelFactory models;
    private AgentRunControl control;
    private AgentExecutionServiceImpl execution;
    private final Caller caller = new Caller("7", "session");

    /** 不配置云沙箱，不发起远端模型请求。 */
    @BeforeEach
    void setUp() throws Exception {
        fixture = new AgentFixture();
        models = mock(AgentModelFactory.class);
        when(models.options(any(), any())).thenReturn(GenerateOptions.builder().build());
        var factory = new HarnessRuntimeFactory(models, fixture.properties, fixture.secrets, fixture.store,
                mock(ISysUserService.class), fixture.conversations());
        control = new AgentRunControl(fixture.store, fixture.properties);
        execution = new AgentExecutionServiceImpl(fixture.store, factory, models, fixture.properties, fixture.json,
                fixture.quota(), control, fixture.conversations(), fixture.files());
    }

    /** 关闭执行监控线程。 */
    @AfterEach
    void tearDown() {
        control.close();
    }

    /** 创建无沙箱的发布版，使用独立视觉开关。 */
    private PublishedAgent publish(boolean vision) {
        var connection = fixture.configs.saveModel(new ModelConfig(null, "模型", Provider.GPT, Protocol.OPENAI_CHAT,
                "https://example.invalid/v1", "test-key", "photo", 16384, true, null, null, null, vision));
        assertThat(connection.visionEnabled()).isEqualTo(vision);
        var release = fixture.publish(fixture.save("chat", connection.id(),
                List.of(), List.of(), List.of(), List.of(), false, null));
        assertThat(fixture.store.release(release.releaseId()).model().visionEnabled()).isEqualTo(vision);
        return release;
    }

    /** 内存生成有效 PNG，避免依赖外部图片。 */
    private byte[] picture() throws Exception {
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(6, 8, BufferedImage.TYPE_INT_RGB), "png", bytes);
        return bytes.toByteArray();
    }

    /** 视觉模型收到图片与文字，第二轮、事件和输入账本不可残留上轮展开的数据。 */
    @Test
    void attachesMediaOnlyToCurrentModelRequest() throws Exception {
        publish(true);
        var image = picture();
        var encoded = Base64.getEncoder().encodeToString(image);
        var calls = new AtomicInteger();
        when(models.create(any(), any())).thenReturn(model((messages, tools) -> {
            var input = fixture.store.json(messages);
            assertThat(tools).extracting(tool -> tool.getName()).doesNotContain("view_image");
            if (calls.incrementAndGet() == 1) {
                assertThat(input).contains("本轮限定内容", encoded, "image/png");
                assertThat(input.indexOf("a.md")).isLessThan(input.indexOf("b.png"));
            } else {
                assertThat(input).doesNotContain("本轮限定内容", encoded);
            }
            return text("已查看", 24, 3);
        }));
        var access = mock(AgentJobAccess.class);
        when(access.current("chat")).thenReturn(caller);
        try (var validators = Validation.buildDefaultValidatorFactory()) {
            var client = new AgentClient(execution, null, null, access, fixture.json, validators.getValidator(),
                    null, fixture.files());
            var note = client.upload("chat", "thread", "a.md", "本轮限定内容".getBytes(StandardCharsets.UTF_8));
            var photo = client.upload("chat", "thread", "b.png", image);
            var reply = client.chat("chat", "请读取附件", "thread", List.of(note.id(), photo.id()));
            assertThat(reply.output()).isEqualTo("已查看");
            assertThat(fixture.store.runDetail(reply.runId()).modelCalls()).singleElement().satisfies(
                    call -> assertThat(call.input()).doesNotContain(encoded, "本轮限定内容"));
            client.chat("chat", "再见", "thread");
            assertThat(calls).hasValue(2);
            assertThatThrownBy(() -> client.chat("chat", "无会话", null, List.of(photo.id())))
                    .hasMessage(ResponseMessage.Agent.INVALID_INVOCATION);
        }
    }

    /** 文本连接可以处理短文本，拒绝图片、乱码、过长内容和未知二进制。 */
    @Test
    void rejectsUnsupportedInputsAtUpload() throws Exception {
        publish(false);
        var files = fixture.files();
        files.uploadForCode("chat", caller, "s", "示例.TXT", new byte[] {65});
        var bytes = picture();
        assertThatThrownBy(() -> files.uploadForCode("chat", caller, "s", "x.png", bytes))
                .hasMessage(ResponseMessage.Agent.FILE_VISION_REQUIRED);
        assertThatThrownBy(() -> files.uploadForCode("chat", caller, "s", "x.txt", new byte[]{-1}))
                .hasMessage(ResponseMessage.Agent.FILE_TEXT_INVALID);
        assertThatThrownBy(() -> files.uploadForCode("chat", caller, "s", "x.md", new byte[65537]))
                .hasMessage(ResponseMessage.Agent.FILE_TEXT_INVALID);
        assertThatThrownBy(() -> files.uploadForCode("chat", caller, "s", "x.zip", bytes))
                .hasMessage(ResponseMessage.Agent.FILE_REQUIRES_SANDBOX);
    }

    /** 仅同时开启视觉和沙箱时注册看图工具。只构造 Harness，不申请云端沙箱。 */
    @Test
    void registersToolOnlyInVisionSandbox() throws Exception {
        var settings = fixture.properties.getE2b();
        settings.setApiKey("test-key");
        settings.setApiBaseUrl("https://example.invalid");
        settings.setDomain("example.invalid");
        var template = fixture.configs.saveCapability(new Capability(null, CapabilityKind.SANDBOX, "picture_box",
                "模板", "", true, null, null, null, new SandboxConfig("example", 300)));
        var factory = new HarnessRuntimeFactory(models, fixture.properties, fixture.secrets, fixture.store,
                mock(ISysUserService.class), fixture.conversations());
        when(models.create(any(), any())).thenReturn(model((messages, tools) -> text("未调用", 1, 1)));
        var vision = publish(true);
        for (var connection : List.of(vision.model(), fixture.model())) {
            var agent = fixture.publish(fixture.save("image" + connection.id(), connection.id(), List.of(),
                    List.of(), List.of(), List.of(), true, template.id()));
            var counter = new AtomicInteger(10);
            var recorder = new RunRecorder(null, "", agent, caller, fixture.store, counter);
            var resources = new ArrayList<AutoCloseable>();
            try (var harness = factory.create(agent, caller, recorder, counter, resources, "s")) {
                assertThat(harness.getDelegate().getToolkit().getToolNames().contains("view_image"))
                        .isEqualTo(connection.visionEnabled());
            } finally {
                for (var resource : resources) resource.close();
            }
        }
    }

    /** 按需启动模板只在整批附件都可直接阅读时延迟同步。 */
    @Test
    void delaysOnlyWhenAllFilesAreDirectlyReadable() throws Exception {
        var template = fixture.configs.saveCapability(new Capability(null, CapabilityKind.SANDBOX, "delay_box",
                "模板", "", true, null, null, null, new SandboxConfig("example", 300, 0, true)));
        var release = fixture.publish(fixture.save("delay", publish(true).model().id(), List.of(),
                List.of(), List.of(), List.of(), true, template.id()));
        var recorder = new RunRecorder(null, "", release, caller, fixture.store, new AtomicInteger(10));
        var filesystem = new ReleasedE2bFilesystemSpec().observe(recorder, sandbox -> {});
        var image = new AgentFileContent("1", "chart.png", picture());
        var other = new AgentFileContent("2", "report.xlsx", new byte[] {1, 2, 3});
        for (var inputs : List.of(List.of(image), List.of(image, other))) {
            recorder.files(new RunFiles(fixture.files(), release.agent().id(), "7", "s", "r", inputs));
            ReflectionTestUtils.invokeMethod(filesystem, "configure", null, null, template.sandbox(), 180);
            assertThat(ReflectionTestUtils.getField(filesystem, "lazy")).isEqualTo(inputs.size() == 1);
        }
    }

    /** 上传和恢复都按会话取文件，旧会话不跟随新发布版改变模型能力。 */
    @Test
    void pinsModelAndReusesOriginalOrderedFilesAcrossResume() throws Exception {
        var release = publish(true);
        long agent = release.agent().id();
        var files = fixture.files();
        var bytes = picture();
        var first = files.uploadForCode("chat", caller, "s", "q.png", bytes);
        var original = fixture.configs.models().getFirst();
        fixture.configs.saveModel(new ModelConfig(original.id(), original.name(), original.provider(), original.protocol(),
                original.baseUrl(), original.apiKey(), original.model(), original.contextWindow(), true, null));
        fixture.configs.publish(agent, "7");
        var next = files.uploadForCode("chat", caller, "s", "other.png", bytes);
        assertThatThrownBy(() -> files.uploadForCode("chat", caller, "new", "q.png", bytes))
                .hasMessage(ResponseMessage.Agent.FILE_VISION_REQUIRED);
        assertThatThrownBy(() -> files.uploadForCode("chat", caller, "s", "q.jpg", bytes))
                .hasMessage(ResponseMessage.Agent.FILE_IMAGE_INVALID);
        assertThatThrownBy(() -> files.uploadForCode("chat", caller, "s", "q.png", new byte[5242881]))
                .hasMessage(ResponseMessage.Agent.FILE_IMAGE_INVALID);
        var ids = List.of(first.id(), next.id()).stream().sorted(Comparator.reverseOrder()).toList();
        for (int i = 0; i < 2; i++) {
            assertThat(files.bind(agent, "7", "s", "run", ids)).extracting(AgentFileContent::id)
                    .containsExactlyElementsOf(ids);
        }
        assertThat(files.list(agent, "7", "s", "run")).hasSize(2);
        assertThatThrownBy(() -> files.bind(agent, "7", "s", "run", List.of(first.id())))
                .hasMessage(ResponseMessage.Agent.FILE_INVALID);
        fixture.conversations().open(agent, "8", "s", release, "标题");
        assertThatThrownBy(() -> files.bind(agent, "8", "s", "other", ids))
                .hasMessage(ResponseMessage.Agent.FILE_NOT_FOUND);
    }
}
