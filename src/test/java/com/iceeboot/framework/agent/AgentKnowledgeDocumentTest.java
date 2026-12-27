package com.iceeboot.framework.agent;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.common.exception.agent.AgentConsoleExceptionHandler;
import com.iceeboot.framework.controller.agent.AgentKnowledgeDocumentController;
import com.iceeboot.framework.dto.create.agent.*;
import com.iceeboot.framework.dto.update.agent.*;
import com.iceeboot.framework.enums.agent.*;
import com.iceeboot.framework.model.agent.*;
import com.iceeboot.framework.service.agent.IAgentKnowledgeDocumentService;
import com.iceeboot.framework.service.agent.impl.AgentKnowledgeDocumentServiceImpl;
import com.iceeboot.framework.service.agent.impl.AgentExecutionServiceImpl;
import com.iceeboot.framework.service.agent.runtime.*;
import com.iceeboot.framework.service.system.ISysUserService;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.ToolSchema;
import com.iceeboot.framework.service.agent.security.AgentJobAccess;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.tool.ToolCallParam;
import org.junit.jupiter.api.*;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 在独立数据库上验证本地检索、文档管理和工具绑定范围。
 * @author CodeIcee
 */
class AgentKnowledgeDocumentTest {
    private AgentFixture fixture;
    private IAgentKnowledgeDocumentService documents;
    private Capability library;

    /** 使用正式知识库接口创建无 HTTP 参数的本地库。 */
    @BeforeEach
    void setup() throws Exception {
        fixture = new AgentFixture();
        var proxy = new ProxyFactory(new AgentKnowledgeDocumentServiceImpl(fixture.jdbc, fixture.secrets));
        var transactions = new DataSourceTransactionManager(fixture.jdbc.getDataSource());
        var attributes = new AnnotationTransactionAttributeSource();
        attributes.setEmbeddedValueResolver(new org.springframework.core.env.StandardEnvironment()::resolveRequiredPlaceholders);
        proxy.addAdvice(new TransactionInterceptor(transactions, attributes));
        documents = (IAgentKnowledgeDocumentService) proxy.getProxy();
        library = createLocal("policies");
    }

    /** 知识库不允许模型填写接口、凭证或脚本。 */
    private Capability createLocal(String code) {
        var request = new AgentKnowledgeDTO();
        request.setName(code);
        request.setCode(code);
        request.setKind(ToolKind.LOCAL);
        request.setEnabled(true);
        request.setUrl("https://example.invalid/");
        request.setScript("must not run");
        var saved = fixture.knowledgeService().addResource(request);
        return fixture.configs.capability(saved.getId());
    }

    /** 构造用于导入的内存文本。 */
    private AgentKnowledgeDocumentDTO document(String name, String content) {
        var request = new AgentKnowledgeDocumentDTO();
        request.setName(name);
        request.setContent(content);
        return request;
    }

    /** 汉字跨界、英文大小写、排序与定量返回。 */
    @Test
    void findsRankedFragmentsWithSources() {
        String content = "🙂".repeat(699) + "差旅报销须上传 PDF 发票，七天内提交";
        var saved = documents.create(library.id(), document("规范.md", content));
        documents.create(library.id(), document("补充.txt", "可以报销交通费"));
        assertThat(saved.chunkCount()).isEqualTo(2);
        assertThat(saved.characterCount()).isEqualTo(content.codePointCount(0, content.length()));
        assertThat(documents.list(library.id())).hasSize(2).allMatch(row -> row.content() == null);
        var request = new AgentKnowledgeSearchDTO();
        request.setLimit(1);
        request.setQuery("差旅报销");
        assertThat(documents.search(library.id(), request)).singleElement().satisfies(match -> {
            assertThat(match.documentId()).isEqualTo(saved.id());
            assertThat(match.name()).isEqualTo("规范.md");
            assertThat(match.chunkIndex()).isEqualTo(2);
            assertThat(match.excerpt()).contains("差旅报销");
        });
        assertThat(documents.searchBound(library, "如何办理差旅报销？").getFirst().documentId()).isEqualTo(saved.id());
        assertThat(documents.searchBound(library, "pdf")).hasSize(1);
        assertThat(documents.searchBound(library, "unknownkeyword")).isEmpty();
        assertThatThrownBy(() -> documents.searchBound(library, " ")).isInstanceOf(IceeBootException.class);
    }

    /** 文档内容即时生效，更新、删除均不允许绕过所属库。 */
    @Test
    void replacesAndDeletesWithoutCrossLibraryAccess() {
        var other = createLocal("private_docs");
        var saved = documents.create(library.id(), document("A.txt", "原有内容"));
        var update = new AgentKnowledgeDocumentUpdateDTO();
        update.setId(saved.id());
        update.setName("B.txt");
        update.setContent("替换成功");
        assertThatThrownBy(() -> documents.detail(other.id(), saved.id())).isInstanceOf(IceeBootException.class);
        assertThatThrownBy(() -> documents.update(other.id(), update)).isInstanceOf(IceeBootException.class);
        assertThatThrownBy(() -> documents.delete(other.id(), saved.id())).isInstanceOf(IceeBootException.class);
        assertThat(documents.searchBound(other, "原有内容")).isEmpty();
        assertThat(documents.update(library.id(), update).name()).isEqualTo("B.txt");
        assertThat(documents.searchBound(library, "原有内容")).isEmpty();
        assertThat(documents.searchBound(library, "替换成功")).hasSize(1);
        documents.delete(library.id(), saved.id());
        assertThat(documents.searchBound(library, "替换成功")).isEmpty();
        assertThat(fixture.jdbc.queryForObject("SELECT COUNT(*) FROM t_agent_knowledge_chunk", Integer.class)).isZero();
    }

    /** 同名文件、二进制伪装、过大资料与空文档都不入库。 */
    @Test
    void rejectsInvalidDocumentsAndDuplicateNames() {
        documents.create(library.id(), document("说明.md", "正文"));
        assertThatThrownBy(() -> documents.create(library.id(), document(" 说明.md ", "覆盖")))
                .hasMessage(ResponseMessage.Agent.KNOWLEDGE_DUPLICATE_DOCUMENT);
        for (String invalid : List.of("\0", "a".repeat(200001), "  ")) {
            assertThatThrownBy(() -> documents.create(library.id(), document("无效", invalid)))
                    .hasMessage(ResponseMessage.Agent.KNOWLEDGE_DOCUMENT_INVALID);
        }
        assertThat(documents.list(library.id())).hasSize(1);
    }

    /** 强制第二片写入失败，验证正文和旧分片能同时回滚。 */
    @Test
    void restoresOriginalDocumentIfChunkWriteFails() {
        var saved = documents.create(library.id(), document("原文.md", "交通报销"));
        fixture.jdbc.execute("ALTER TABLE t_agent_knowledge_chunk ADD CONSTRAINT test_fail_second CHECK(chunk_index=1)");
        var update = new AgentKnowledgeDocumentUpdateDTO();
        update.setId(saved.id());
        update.setName("新版.md");
        update.setContent("新内容".repeat(300));
        assertThatThrownBy(() -> documents.update(library.id(), update)).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(documents.detail(library.id(), saved.id())).isEqualTo(saved);
        assertThat(documents.searchBound(library, "交通报销")).hasSize(1);
        assertThat(documents.searchBound(library, "新内容")).isEmpty();
    }

    /** 两个并发写入竞争最后一个名额，只能导入一篇。 */
    @Test
    void enforcesDocumentCapacityAcrossConcurrentWriters() throws Exception {
        for (int index = 0; index < 99; index++) {
            documents.create(library.id(), document("说明" + index, "内容"));
        }
        var barrier = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> tryCreate(barrier, "一"));
            var second = executor.submit(() -> tryCreate(barrier, "二"));
            assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("成功", ResponseMessage.Agent.KNOWLEDGE_DOCUMENT_LIMIT);
        }
        assertThat(documents.list(library.id())).hasSize(100);
    }

    /** 同时发起新增请求并收集业务错误。 */
    private String tryCreate(CyclicBarrier barrier, String name) throws Exception {
        barrier.await(5, TimeUnit.SECONDS);
        try {
            documents.create(library.id(), document(name, "内容"));
            return "成功";
        } catch (IceeBootException failure) {
            return failure.getMessage();
        }
    }

    /** TOOL 不能冒充本地库，已有 HTTP 连接继续工作且不可原地跨类型替换。 */
    @Test
    void separatesToolAndKnowledgeKinds() {
        assertThat(library.tool().url()).isEmpty();
        assertThat(library.tool().script()).isNull();
        assertThatThrownBy(() -> fixture.configs.saveCapability(new Capability(null, CapabilityKind.TOOL,
                "bypass", "攻击", "", true, null, library.tool(), null, null)))
                .hasMessage(ResponseMessage.Agent.KNOWLEDGE_LOCAL_REQUIRED);
        var external = fixture.configs.saveCapability(new Capability(null, CapabilityKind.KNOWLEDGE, "external",
                "远程", "", true, null, new ToolConfig(ToolKind.HTTP, "https://example.invalid/search",
                "POST", Map.of(), Map.of("type", "object"), null, false, null), null, null));
        assertThat(fixture.configs.capability(external.id()).tool().kind()).isEqualTo(ToolKind.HTTP);
        assertThatThrownBy(() -> documents.create(external.id(), document("a", "b")))
                .hasMessage(ResponseMessage.Agent.KNOWLEDGE_LOCAL_REQUIRED);
        assertThatThrownBy(() -> fixture.configs.saveCapability(new Capability(external.id(), CapabilityKind.KNOWLEDGE,
                external.code(), "变更", "", true, null, library.tool(), null, null)))
                .hasMessage(ResponseMessage.Agent.KNOWLEDGE_KIND_IMMUTABLE);
    }

    /** 模拟模型给出的 JSON 参数。 */
    private ToolCallParam call(Map<String, Object> input) {
        return ToolCallParam.builder().input(input).toolUseBlock(
                ToolUseBlock.builder().id("call").name(library.code()).input(input).build()).build();
    }

    /** 只发布本地知识库，禁用脚本与沙箱。 */
    private PublishedAgent publishReader() {
        var spec = new AgentSpec(null, "reader", "阅读", "", "", "回答问题", fixture.model().id(), null, 5,
                true, false, null, false, OutputFormat.TEXT, Map.of(), null,
                List.of(), List.of(), List.of(), List.of(library.id()), List.of(), Map.of());
        return fixture.publish(fixture.configs.saveAgent(spec));
    }

    /** 从已发布配置构造真实 Harness，模拟模型发起检索并根据命中的原文回答。 */
    @Test
    void invokesPublishedLibraryFromHarness() {
        var privateLibrary = createLocal("private_docs");
        documents.create(privateLibrary.id(), document("未授权.md", "每月报销暗号 PRIVATE"));
        documents.create(library.id(), document("规则.md", "每月报销截止日期为二十五日"));
        publishReader();
        var models = mock(AgentModelFactory.class);
        when(models.options(any(), any())).thenReturn(GenerateOptions.builder().build());
        var calls = new AtomicInteger();
        when(models.create(any(), any())).thenReturn(HarnessExecutionTest.model((messages, tools) -> {
            assertThat(tools).extracting(ToolSchema::getName)
                    .contains("policies").doesNotContain("private_docs", "execute");
            if (calls.getAndIncrement() == 0) {
                assertThat(fixture.store.json(messages)).doesNotContain("二十五日");
                return HarnessExecutionTest.tool("policies", Map.of("query", "报销"));
            }
            assertThat(fixture.store.json(messages)).contains("规则.md", "二十五日").doesNotContain("PRIVATE");
            return HarnessExecutionTest.text("依据规则.md，每月二十五日截止。", 25, 8);
        }));
        var runtime = new HarnessRuntimeFactory(models, fixture.properties, fixture.secrets, fixture.store,
                mock(ISysUserService.class), fixture.conversations());
        ReflectionTestUtils.setField(runtime, "knowledgeDocuments", documents);
        var control = new AgentRunControl(fixture.store, fixture.properties);
        try {
            var execution = new AgentExecutionServiceImpl(fixture.store, runtime, models, fixture.properties,
                    fixture.json, fixture.quota(), control, fixture.conversations(), fixture.files());
            var answer = execution.invoke("reader", new InvokeRequest("报销何时截止？", null), new Caller("1", "token"));
            assertThat(answer.output()).contains("二十五日");
            assertThat(calls).hasValue(2);
            assertThat(fixture.store.runDetail(answer.runId()).modelCalls()).hasSize(2);
        } finally {
            control.close();
            runtime.closeMcpClients();
        }
    }

    /** 发布后查询范围不可由模型变更，停用和删除会立即撤销文档访问。 */
    @Test
    void checksLiveAuthorizationEvenForExistingSnapshots() {
        var release = publishReader();
        documents.create(library.id(), document("公示", "每月报销"));
        var tool = new KnowledgeSearchTool(release.capabilities().getFirst(), documents, new com.iceeboot.config.agent.AgentProperties());
        var valid = call(Map.of("query", "报销"));
        assertThat(tool.callAsync(valid).block().getState()).isEqualTo(ToolResultState.SUCCESS);
        var forged = call(Map.of("query", "报销", "knowledgeId", 999));
        assertThat(tool.callAsync(forged).block().getState()).isNotEqualTo(ToolResultState.SUCCESS);
        fixture.jdbc.update("UPDATE t_agent_knowledge SET enabled=FALSE WHERE id=?", library.id());
        assertThat(tool.callAsync(valid).block().getState()).isNotEqualTo(ToolResultState.SUCCESS);
        fixture.knowledgeService().deleteResource(library.id());
        assertThatThrownBy(() -> documents.searchBound(library, "报销")).isInstanceOf(IceeBootException.class);
        assertThat(fixture.jdbc.queryForObject("SELECT COUNT(*) FROM t_agent_knowledge_document", Integer.class)).isZero();
        assertThat(fixture.jdbc.queryForObject("SELECT COUNT(*) FROM t_agent_knowledge_chunk", Integer.class)).isZero();
    }

    /** 每个文档接口单独复核超级管理员，列表与详情分别返回元数据与正文。 */
    @Test
    void controlsAllDocumentEndpoints() throws Exception {
        var access = mock(AgentJobAccess.class);
        var mvc = MockMvcBuilders.standaloneSetup(new AgentKnowledgeDocumentController(documents, access))
                .setControllerAdvice(new AgentConsoleExceptionHandler()).build();
        String path = "/v1/agent-console/knowledge/" + library.id();
        String json = fixture.json.writeValueAsString(document("FAQ.md", "测试内容"));
        mvc.perform(post(path + "/documents").contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isOk()).andExpect(jsonPath("$.result.name").value("FAQ.md"));
        long id = documents.list(library.id()).getFirst().id();
        mvc.perform(get(path + "/documents")).andExpect(jsonPath("$.result[0].content").doesNotExist());
        mvc.perform(get(path + "/documents/" + id)).andExpect(jsonPath("$.result.content").value("测试内容"));
        mvc.perform(post(path + "/search").contentType(MediaType.APPLICATION_JSON).content("{\"query\":\"测试\"}"))
                .andExpect(jsonPath("$.result[0].chunkIndex").value(1));
        mvc.perform(put(path + "/documents").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + id + ",\"name\":\"new.txt\",\"content\":\"更新\"}"))
                .andExpect(jsonPath("$.result.name").value("new.txt"));
        mvc.perform(delete(path + "/documents/" + id)).andExpect(status().isOk());
        verify(access, times(6)).admin();
    }
}
