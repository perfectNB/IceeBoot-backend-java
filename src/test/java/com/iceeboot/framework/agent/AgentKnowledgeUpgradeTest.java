package com.iceeboot.framework.agent;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.controller.agent.AgentKnowledgeDocumentController;
import com.iceeboot.framework.dto.create.agent.AgentKnowledgeDTO;
import com.iceeboot.framework.enums.agent.AgentProgressType;
import com.iceeboot.framework.enums.agent.OutputFormat;
import com.iceeboot.framework.enums.agent.ToolKind;
import com.iceeboot.framework.model.agent.*;
import com.iceeboot.framework.service.agent.IAgentKnowledgeDocumentService;
import com.iceeboot.framework.service.agent.impl.AgentExecutionServiceImpl;
import com.iceeboot.framework.service.agent.impl.AgentKnowledgeDocumentServiceImpl;
import com.iceeboot.framework.service.agent.runtime.*;
import com.iceeboot.framework.service.agent.security.AgentJobAccess;
import com.iceeboot.framework.service.system.ISysUserService;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.ToolSchema;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 独立校验文件导入、发布范围、跨库检索和可定位的引用。
 * @author CodeIcee
 */
class AgentKnowledgeUpgradeTest {
    private AgentFixture fixture;
    private IAgentKnowledgeDocumentService documents;
    private Capability first;
    private Capability second;

    /** 两个本地库各有独立授权和文档列表。 */
    @BeforeEach
    void setup() throws Exception {
        fixture = new AgentFixture();
        var proxy = new ProxyFactory(new AgentKnowledgeDocumentServiceImpl(fixture.jdbc, fixture.secrets));
        var transactions = new DataSourceTransactionManager(fixture.jdbc.getDataSource());
        var attributes = new AnnotationTransactionAttributeSource();
        attributes.setEmbeddedValueResolver(new org.springframework.core.env.StandardEnvironment()::resolveRequiredPlaceholders);
        proxy.addAdvice(new TransactionInterceptor(transactions, attributes));
        documents = (IAgentKnowledgeDocumentService) proxy.getProxy();
        first = library("travel");
        second = library("cost");
    }

    /** 创建已启用的本地库。 */
    private Capability library(String code) {
        var request = new AgentKnowledgeDTO();
        request.setName(code);
        request.setCode(code);
        request.setKind(ToolKind.LOCAL);
        request.setEnabled(true);
        var created = fixture.knowledgeService().addResource(request);
        return fixture.configs.capability(created.getId());
    }

    /** 通过真实批量入口提取单个文件。 */
    private long add(Capability library, String name, String content) {
        return documents.importFile(library.id(), name, content.getBytes(StandardCharsets.UTF_8)).documentId();
    }

    /** 检查输入字节格式、鉴权、重复内容和名称冲突。 */
    @Test
    void importsIndependentlyAndDeduplicates() throws Exception {
        var access = mock(AgentJobAccess.class);
        var mvc = MockMvcBuilders.standaloneSetup(new AgentKnowledgeDocumentController(documents, access)).build();
        String path = "/v1/agent-console/knowledge/" + first.id() + "/import";
        for (int i = 0; i < 2; i++) {
            var file = new org.springframework.mock.web.MockMultipartFile("file", "prices" + i + ".csv",
                    "text/csv", "\uFEFF名称,价格\r\n报销,500".getBytes(StandardCharsets.UTF_8));
            mvc.perform(multipart(path).file(file)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.result.duplicate").value(i > 0))
                    .andExpect(jsonPath("$.result.name").value("prices0.csv"));
        }
        verify(access, times(2)).admin();
        assertThatThrownBy(() -> add(first, "prices0.csv", "不同正文")).hasMessage(ResponseMessage.Agent.KNOWLEDGE_DUPLICATE_DOCUMENT);
        assertThat(documents.list(first.id())).hasSize(1);
        var id = documents.list(first.id()).getFirst().id();
        assertThat(documents.detail(first.id(), id).content()).isEqualTo("名称,价格\n报销,500");
        assertThat(add(second, "prices0.csv", "名称,价格\n报销,500")).isNotEqualTo(id);
    }

    /** 原件不得以明文入库，且密钥轮换后仍能下载包含 BOM 和回车符的原始字节。 */
    @Test
    void downloadsEncryptedSourceAfterRotation() throws Exception {
        String source = "\uFEFF名称,价格\r\n报销,500";
        long id = add(first, "价格.csv", source);
        var raw = fixture.jdbc.queryForObject("SELECT source_cipher FROM t_agent_knowledge_document WHERE id=?", String.class, id);
        assertThat(raw).startsWith("enc:v2:primary:").doesNotContain("报销");
        assertThat(documents.list(first.id()).getFirst().hasSource()).isTrue();
        assertThat(documents.detail(first.id(), id).hasSource()).isTrue();
        assertThatThrownBy(() -> documents.download(second.id(), id)).hasMessage(ResponseMessage.Agent.KNOWLEDGE_SOURCE_MISSING);
        byte[] replacement = new byte[32];
        java.util.Arrays.fill(replacement, (byte) 9);
        fixture.properties.getDecryptionKeys().put("primary", fixture.properties.getEncryptionKey());
        fixture.properties.setEncryptionKeyId("next");
        fixture.properties.setEncryptionKey(java.util.Base64.getEncoder().encodeToString(replacement));
        fixture.rotation().rotate();
        fixture.properties.getDecryptionKeys().remove("primary");
        var access = mock(AgentJobAccess.class);
        var mvc = MockMvcBuilders.standaloneSetup(new AgentKnowledgeDocumentController(documents, access)).build();
        mvc.perform(get("/v1/agent-console/knowledge/" + first.id() + "/documents/" + id + "/source"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(content().bytes(source.getBytes(StandardCharsets.UTF_8)));
        verify(access).admin();
        documents.delete(first.id(), id);
        assertThatThrownBy(() -> documents.download(first.id(), id)).hasMessage(ResponseMessage.Agent.KNOWLEDGE_SOURCE_MISSING);
    }

    /** 保存冲突保留原件，手动替换正文成功后原件与正文不得混用。 */
    @Test
    void clearsSourceOnlyOnSuccessfulEdit() {
        long id = add(first, "费用.csv", "保留原件");
        add(first, "冲突.csv", "不同内容");
        var update = new com.iceeboot.framework.dto.update.agent.AgentKnowledgeDocumentUpdateDTO();
        update.setId(id);
        update.setName("冲突.csv");
        update.setContent("替换正文");
        assertThatThrownBy(() -> documents.update(first.id(), update))
                .hasMessage(ResponseMessage.Agent.KNOWLEDGE_DUPLICATE_DOCUMENT);
        assertThat(documents.download(first.id(), id).content()).isEqualTo("保留原件".getBytes(StandardCharsets.UTF_8));
        update.setName("费用.csv");
        assertThat(documents.update(first.id(), update).hasSource()).isFalse();
        assertThatThrownBy(() -> documents.download(first.id(), id)).hasMessage(ResponseMessage.Agent.KNOWLEDGE_SOURCE_MISSING);
        assertThat(fixture.jdbc.queryForObject("SELECT source_cipher FROM t_agent_knowledge_document WHERE id=?", String.class, id)).isNull();
    }

    /** 两种表格只读取可见数据，不运行公式。 */
    @Test
    void readsOrdinarySpreadsheets() throws Exception {
        for (Workbook workbook : List.of(new HSSFWorkbook(), new XSSFWorkbook())) {
            try (workbook; var bytes = new ByteArrayOutputStream()) {
                var sheet = workbook.createSheet("费用");
                var row = sheet.createRow(0);
                row.createCell(0).setCellValue("报销");
                row.createCell(1).setCellValue(800);
                row.createCell(2).setCellFormula("1+2");
                workbook.createSheet("内部").createRow(0).createCell(0).setCellValue("不公开");
                workbook.setSheetHidden(1, true);
                workbook.write(bytes);
                String name = "表格.xls";
                if (workbook instanceof XSSFWorkbook) name = "表格.xlsx";
                assertThat(KnowledgeImportReader.parse(name, bytes.toByteArray()).getContent())
                        .contains("费用", "报销", "800").doesNotContain("1+2", "不公开");
            }
        }
    }

    /** 未知、损坏和超限文件绝不写库。 */
    @Test
    void rejectsMalformedFiles() {
        for (String name : List.of("bad.xls", "bad.xlsx", "bad.pdf", "bad.docx", "bad.exe", "bad.csv")) {
            assertThatThrownBy(() -> KnowledgeImportReader.parse(name, new byte[]{-1})).isInstanceOf(IceeBootException.class);
        }
        assertThatThrownBy(() -> KnowledgeImportReader.parse("big.txt", new byte[KnowledgeImportReader.MAX_BYTES + 1]))
                .hasMessage(ResponseMessage.Agent.KNOWLEDGE_FILE_INVALID);
        assertThat(documents.list(first.id())).isEmpty();
    }

    /** 以真实草稿和版本构造可发布范围。 */
    private PublishedAgent release(AgentKnowledgeSearch options, List<String> confirm) {
        var spec = new AgentSpec(null, "reader", "阅读", "", "", "回答问题", fixture.model().id(), null, 5,
                true, false, null, false, OutputFormat.TEXT, Map.of(), null,
                List.of(), List.of(), List.of(), List.of(first.id(), second.id()), List.of(), Map.of(),
                false, confirm, null, options);
        var json = fixture.json.<com.fasterxml.jackson.databind.node.ObjectNode>valueToTree(spec);
        json.putObject("runLimits").put("requireCitation", true);
        return fixture.publish(fixture.configs.saveAgent(fixture.json.convertValue(json, AgentSpec.class)));
    }

    /** 空范围和跨库文档都必须拒绝，不能回退到全库。 */
    @Test
    void rejectsUnboundDocuments() {
        long privateId = add(second, "内部.txt", "内部资料");
        assertThatThrownBy(() -> new AgentKnowledgeSearch(5, 1, Map.of(first.id(), List.of())))
                .hasMessage(ResponseMessage.Agent.KNOWLEDGE_SCOPE_INVALID);
        var wrong = new AgentKnowledgeSearch(5, 1, Map.of(first.id(), List.of(privateId)));
        assertThatThrownBy(() -> release(wrong, List.of())).hasMessage(ResponseMessage.Agent.KNOWLEDGE_SCOPE_INVALID);
    }

    /** 开启合并后原工具的审批不能被静默绕过。 */
    @Test
    void rejectsStaleApproval() {
        assertThatThrownBy(() -> release(new AgentKnowledgeSearch(5, 1, Map.of()), List.of(first.code())))
                .hasMessage(ResponseMessage.Agent.CONFIRM_TOOLS_INVALID);
    }

    /** 最低分、文档过滤和条数限制必须在数据库查询中生效。 */
    @Test
    void filtersBeforeRanking() {
        long allowed = add(first, "费用.md", "差旅标准");
        add(first, "新政策.md", "差旅标准报销");
        var options = new AgentKnowledgeSearch(1, 1, Map.of(first.id(), List.of(allowed)));
        assertThat(documents.searchBound(first, "差旅报销", options)).extracting("documentId").containsExactly(allowed);
        assertThat(documents.searchBound(first, "差旅报销", new AgentKnowledgeSearch(1, 21, options.documentIds()))).isEmpty();
        documents.delete(first.id(), allowed);
        assertThat(documents.searchBound(first, "差旅报销", options)).isEmpty();
    }

    /** 检查 Harness 只注册统一工具，并检验实际到达模型的出处、合并和局部不可用提示。 */
    @Test
    void returnsBoundEvidenceAndSurvivesPartialFailure() {
        long allowed = add(first, "费用.md", "差旅报销上限八百");
        add(first, "内部.md", "差旅报销暗号 PRIVATE");
        add(second, "副本.md", "差旅报销上限八百");
        var options = new AgentKnowledgeSearch(3, 1, Map.of(first.id(), List.of(allowed)));
        var snapshot = release(options, List.of());
        assertThat(snapshot.agent().knowledgeSearch()).isEqualTo(options);
        var models = mock(AgentModelFactory.class);
        when(models.options(any(), any())).thenReturn(GenerateOptions.builder().build());
        var calls = new AtomicInteger();
        String cite = "【K" + first.id() + "-D" + allowed + "-C1】";
        when(models.create(any(), any())).thenReturn(HarnessExecutionTest.model((messages, tools) -> {
            int index = calls.getAndIncrement();
            assertThat(tools).extracting(ToolSchema::getName).contains("search_knowledge").doesNotContain("travel", "cost");
            if (index % 2 == 0) return HarnessExecutionTest.tool("search_knowledge", Map.of("query", "报销"));
            String content = fixture.store.json(messages);
            assertThat(content).contains(cite, "八百", "费用.md").doesNotContain("PRIVATE", "副本.md");
            if (index == 3) assertThat(content).contains("cost");
            return HarnessExecutionTest.text("上限八百" + cite, 25, 8);
        }));
        var runtime = new HarnessRuntimeFactory(models, fixture.properties, fixture.secrets, fixture.store,
                mock(ISysUserService.class), fixture.conversations());
        ReflectionTestUtils.setField(runtime, "knowledgeDocuments", documents);
        var control = new AgentRunControl(fixture.store, fixture.properties);
        try {
            var execution = new AgentExecutionServiceImpl(fixture.store, runtime, models, fixture.properties,
                    fixture.json, fixture.quota(), control, fixture.conversations(), fixture.files());
            var caller = new Caller("1", "token");
            var events = execution.stream("reader", new InvokeRequest("报销", "scope-demo"), caller)
                    .collectList().block(java.time.Duration.ofSeconds(10));
            assertThat(events).isNotNull();
            var result = events.stream().filter(item -> item.type() == AgentProgressType.TOOL_FINISHED)
                    .findFirst().orElseThrow();
            assertThat(result.toolName()).isEqualTo("search_knowledge");
            assertThat(result.status()).isEqualTo("SUCCESS");
            assertThat(result.text()).startsWith("{\"sources\":[\"" + cite + "\"]");
            assertThat(events.getLast().text()).contains(cite);
            fixture.jdbc.update("UPDATE t_agent_knowledge SET enabled=FALSE WHERE id=?", second.id());
            assertThat(execution.invoke("reader", new InvokeRequest("报销", null), caller).output()).contains(cite);
            assertThat(calls).hasValue(4);
            when(models.create(any(), any())).thenReturn(HarnessExecutionTest.model(
                    (messages, tools) -> HarnessExecutionTest.text("未检索却使用旧引用" + cite, 5, 6)));
            assertThatThrownBy(() -> execution.invoke("reader", new InvokeRequest("报销", "scope-demo"), caller))
                    .hasMessage(ResponseMessage.Agent.MISSING_CITATION);
        } finally {
            control.close();
            runtime.closeMcpClients();
        }
    }
}
