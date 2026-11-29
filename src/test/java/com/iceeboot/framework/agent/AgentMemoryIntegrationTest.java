package com.iceeboot.framework.agent;

import com.iceeboot.framework.dto.update.agent.MemoryRequest;
import com.iceeboot.framework.enums.agent.MemoryScope;
import com.iceeboot.framework.mapper.agent.*;
import com.iceeboot.framework.model.agent.*;
import com.iceeboot.framework.model.agent.memory.MemoryData.*;
import com.iceeboot.framework.service.agent.impl.AgentExecutionServiceImpl;
import com.iceeboot.framework.service.agent.memory.*;
import com.iceeboot.framework.service.agent.runtime.*;
import com.iceeboot.framework.service.agent.support.AgentJsonCodec;
import com.iceeboot.framework.service.system.ISysUserService;
import io.agentscope.core.model.GenerateOptions;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import java.util.*;
import static com.iceeboot.framework.enums.agent.MemoryScope.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class AgentMemoryIntegrationTest {
    AgentFixture f;
    MemorySettingsService settings;
    MemoryProfileService profiles;
    MemoryChangeService changes;
    AgentMemoryJobMapper jobs;
    AgentModelFactory models;
    AgentRunControl control;
    AgentExecutionServiceImpl chat;
    MemoryExtractionWorker worker;
    AgentView agent;
    long id;

    @BeforeEach void setup() throws Exception {
        f = new AgentFixture();
        var mapper = f.mapper(AgentMemoryMapper.class);
        jobs = f.mapper(AgentMemoryJobMapper.class);
        var tx = new DataSourceTransactionManager(f.jdbc.getDataSource());
        settings = AgentFixture.transactional(f.memorySettings(), tx);
        var json = new AgentJsonCodec(f.json);
        profiles = AgentFixture.transactional(new MemoryProfileService(mapper, jobs, settings, json, f.secrets), tx);
        changes = AgentFixture.transactional(new MemoryChangeService(mapper, jobs, settings, profiles, json, f.secrets), tx);
        models = mock(AgentModelFactory.class);
        when(models.options(any(), any())).thenReturn(GenerateOptions.builder().build());
        control = new AgentRunControl(f.store, f.properties);
        var harness = new HarnessRuntimeFactory(models, f.properties, f.secrets, f.store,
                mock(ISysUserService.class), f.conversations(), f.memoryTurns(), f.sandboxes);
        chat = new AgentExecutionServiceImpl(f.store, harness, models, f.properties, f.json, f.quota(),
                control, f.conversations(), f.files());
        worker = new MemoryExtractionWorker(jobs, changes, f.store, f.quota(), models, json);
        agent = f.save("memory", f.model().id(), List.of(), List.of(), List.of(), List.of(), false, null);
        id = agent.draft().id();
    }
    @AfterEach void close() { control.close(); }

    void enable(MemoryScope scope) {
        settings.save(scope, id, new MemoryRequest.PolicyDTO(0, true, false, "提取明确偏好",
                Map.of("language", FieldType.TEXT, "city", FieldType.TEXT)));
    }

    void reply(String value) {
        when(models.create(any(), any())).thenReturn(HarnessExecutionTest.model((messages, tools) ->
                HarnessExecutionTest.text(value, 3, 2)));
    }

    void chat(String message, String session) {
        reply("收到");
        chat.invoke("memory", new InvokeRequest(message, session), new Caller("7", "token"));
    }

    void extract(MemoryScope scope) {
        var updates = new Extraction(List.of(
                new Suggestion(scope, "language", "Java", "我使用 Java"),
                new Suggestion(scope, "city", "上海", "不存在的原文")));
        reply(f.store.json(updates));
        worker.poll();
    }

    void update(MemoryScope scope, String field, String value, String quote, String session) {
        var round = new java.util.concurrent.atomic.AtomicInteger();
        when(models.create(any(), any())).thenReturn(HarnessExecutionTest.model((messages, tools) -> {
            if (round.getAndIncrement() == 0) {
                assertThat(tools).extracting(io.agentscope.core.model.ToolSchema::getName)
                        .contains("recall_memory", "update_memory");
                assertThat(messages).anyMatch(m -> m.getContentBlocks(io.agentscope.core.message.ToolResultBlock.class)
                        .stream().anyMatch(r -> "recall_memory".equals(r.getName())));
                return HarnessExecutionTest.tool("update_memory", Map.of("scope", scope.name(), "field", field,
                        "value", value, "quote", quote));
            }
            return HarnessExecutionTest.text("收到", 3, 2);
        }));
        chat.invoke("memory", new InvokeRequest("请记住：" + quote, session), new Caller("7", "token"));
        assertThat(round.get()).isGreaterThan(1);
    }

    // 模拟升级前已经排队的任务。
    void legacyQueued(PublishedAgent release, String session, String input) {
        chat(input, session);
        var message = f.conversations().messages(id, "7", session, Long.MAX_VALUE).stream()
                .filter(m -> m.getRole().equals("user")).reduce((a, b) -> b).orElseThrow();
        for (Target target : f.memoryTurns().prepare(release, "7").targets()) {
            var scope = target.rule().scope();
            f.mapper(AgentMemoryMapper.class).ensureProfile(scope.name(), scope.policyAgent(id), scope.owner("7"),
                    f.secrets.encrypt(f.store.json(new Document())));
        }
        var job = new com.iceeboot.framework.entity.agent.MemoryJobDO();
        job.setSourceRunId(message.getRunId());
        job.setSourceSessionId(session);
        job.setSourceUserId("7");
        job.setSourceAgentId(id);
        job.setSourceReleaseId(release.releaseId());
        job.setPolicySnapshotCiphertext(f.secrets.encrypt(f.store.json(f.memoryTurns().prepare(release, "7").targets())));
        job.setRequestCiphertext(f.secrets.encrypt(f.store.json(new Source(message.getId(), input))));
        jobs.insert(job, "MODEL_TURN", "PENDING");
    }

    @Test void writesThroughToolAndRecallsAcrossSessionsOnlyForOwner() {
        enable(AGENT_USER);
        f.publish(agent);
        chat("我使用 Java", "no_update");
        assertThat(jobs.next(System.currentTimeMillis())).isNull();
        assertThat(profiles.view(AGENT_USER, id, "7").values()).isEmpty();
        update(AGENT_USER, "language", "Java", "我使用 Java", "one");
        var transcript = f.conversations().messages(id, "7", "one", Long.MAX_VALUE);
        assertThat(transcript.getFirst().getMemoryReceipts()).isEmpty();
        assertThat(transcript.getLast().getMemoryReceipts()).containsExactly("RECALL_EMPTY", "SAVED");
        assertThat(profiles.view(AGENT_USER, id, "7").values()).containsExactly(Map.entry("language", "Java"));
        assertThat(profiles.view(AGENT_USER, id, "8").values()).isEmpty();
        assertThat(profiles.view(AGENT_USER, id + 1, "7").values()).isEmpty();
        assertThat(f.jdbc.queryForObject("SELECT profile_ciphertext FROM t_agent_memory_profile", String.class))
                .startsWith("enc:").doesNotContain("Java");
        assertThat(jobs.next(System.currentTimeMillis())).isNull();
        when(models.create(any(), any())).thenReturn(HarnessExecutionTest.model((messages, tools) -> {
            assertThat(f.store.json(messages)).contains("Java");
            return HarnessExecutionTest.text("收到", 1, 1);
        }));
        chat.invoke("memory", new InvokeRequest("你好", "another"), new Caller("7", "token"));
        assertThat(f.conversations().messages(id, "7", "another", Long.MAX_VALUE)).hasSize(2)
                .noneMatch(m -> m.getContent().contains("Java"));
    }

    @Test void privateUpdatesDefaultToAutomaticAndExistingCandidatesStillNeedTheirOwner() {
        assertThat(settings.rule(AGENT_USER, id).reviewRequired()).isFalse();
        assertThat(settings.rule(AGENT, id).reviewRequired()).isTrue();
        var fields = Map.of("language", FieldType.TEXT);
        settings.save(AGENT_USER, id, new MemoryRequest.PolicyDTO(0, true, true, "语言", fields));
        f.publish(agent);
        update(AGENT_USER, "language", "Java", "我使用 Java", "original");
        var candidate = changes.pending(AGENT_USER, id, "7").getFirst();
        settings.save(AGENT_USER, id, new MemoryRequest.PolicyDTO(1, true, false, "语言", fields));
        assertThat(profiles.view(AGENT_USER, id, "7").values()).isEmpty();
        assertThat(changes.pending(AGENT_USER, id, "8")).isEmpty();
        assertThat(changes.review(AGENT_USER, id, "7", candidate.id(), true)).isTrue();
        assertThat(profiles.view(AGENT_USER, id, "7").values()).containsEntry("language", "Java");
    }

    @Test void explicitRecallReadsLatestAuthorizedFieldsDuringSameTurn() {
        enable(USER);
        settings.share("7", id, new MemoryRequest.GrantDTO(0, Set.of("city", "language"), Set.of()));
        profiles.edit(USER, 0, "7", "city", "成都", 0);
        profiles.edit(USER, 0, "7", "language", "Python", 2);
        f.publish(agent);
        var round = new java.util.concurrent.atomic.AtomicInteger();
        when(models.create(any(), any())).thenReturn(HarnessExecutionTest.model((messages, tools) -> {
            String payload = f.store.json(messages);
            if (round.getAndIncrement() == 0) {
                assertThat(payload).contains("成都", "Python");
                settings.share("7", id, new MemoryRequest.GrantDTO(1, Set.of("city"), Set.of()));
                profiles.edit(USER, 0, "7", "city", "广州", 3);
                return HarnessExecutionTest.tool("recall_memory", Map.of());
            }
            assertThat(payload).contains("广州").doesNotContain("成都", "Python");
            return HarnessExecutionTest.text("收到", 1, 1);
        }));
        chat.invoke("memory", new InvokeRequest("现在呢", "fresh"), new Caller("7", "token"));
        assertThat(round.get()).isEqualTo(2);
    }

    @Test void readGrantDoesNotAuthorizeWritingTheField() {
        enable(USER);
        settings.share("7", id, new MemoryRequest.GrantDTO(0, Set.of("language"), Set.of()));
        f.publish(agent);
        update(USER, "language", "Java", "请用 Java", "read_only");
        assertThat(profiles.view(USER, 0, "7").values()).isEmpty();
        assertThat(f.jdbc.queryForObject("SELECT COUNT(*) FROM t_agent_memory_change", Long.class)).isZero();
    }

    @Test void forgetBlocksInflightExtractionAndExplicitManualEditRestoresField() {
        enable(AGENT_USER);
        var release = f.publish(agent);
        legacyQueued(release, "one", "我使用 Java");
        var before = profiles.view(AGENT_USER, id, "7");
        profiles.edit(AGENT_USER, id, "7", "language", null, before.revision());
        extract(AGENT_USER);
        assertThat(profiles.view(AGENT_USER, id, "7").values()).isEmpty();
        assertThat(f.memoryTurns().prepare(release, "7").targets().getFirst().writable()).doesNotContain("language");
        assertThatThrownBy(() -> profiles.edit(AGENT_USER, id, "7", "language", "Rust", before.revision()))
                .hasMessageContaining("刷新");
        profiles.edit(AGENT_USER, id, "7", "language", "Rust", before.revision() + 1);
        assertThat(f.memoryTurns().prepare(release, "7").values().toString()).contains("Rust");
    }

    @Test void sharedExperienceRequiresReviewAndUserGrantCanBeRevokedWhileJobIsPending() {
        enable(AGENT);
        enable(USER);
        var release = f.publish(agent);
        settings.share("7", id, new MemoryRequest.GrantDTO(0, Set.of("city"), Set.of("language")));
        profiles.edit(USER, 0, "7", "language", "Python", 0);
        profiles.edit(USER, 0, "7", "city", "长沙", 2);
        assertThat(f.memoryTurns().prepare(release, "7").values().toString()).contains("长沙").doesNotContain("Python");
        legacyQueued(release, "one", "我使用 Java");
        settings.share("7", id, new MemoryRequest.GrantDTO(1, Set.of(), Set.of()));
        extract(USER);
        assertThat(profiles.view(USER, 0, "7").values()).containsEntry("language", "Python");
        assertThat(f.memoryTurns().prepare(release, "7").values()).isEmpty();
        update(AGENT, "language", "导出前检查字段", "导出前应检查字段", "one");
        assertThat(profiles.view(AGENT, id, "7").values()).isEmpty();
        var candidate = changes.pending(AGENT, id, "7").getFirst();
        assertThat(changes.review(AGENT, id, "admin", candidate.id(), true)).isTrue();
        assertThat(f.memoryTurns().prepare(release, "8").values().toString()).contains("导出前检查字段");
    }

    @Test void disablingAndChangingPolicyRespectsPublishedSnapshotAndInvalidatesOldReviews() {
        enable(AGENT);
        var first = f.publish(agent);
        update(AGENT, "city", "导出前验算", "导出前应验算", "one");
        long candidate = changes.pending(AGENT, id, "ops").getFirst().id();
        settings.save(AGENT, id, new MemoryRequest.PolicyDTO(1, true, true, "新提示词",
                Map.of("language", FieldType.TEXT, "city", FieldType.TEXT, "steps", FieldType.TEXT)));
        assertThat(changes.review(AGENT, id, "ops", candidate, true)).isFalse();
        assertThat(f.memoryTurns().prepare(first, "7").targets().getFirst().writable()).doesNotContain("steps");
        var next = f.publish(agent);
        assertThat(f.memoryTurns().prepare(next, "7").targets().getFirst().writable()).contains("steps");
        settings.save(AGENT, id, new MemoryRequest.PolicyDTO(2, false, true, "停用",
                Map.of("language", FieldType.TEXT, "city", FieldType.TEXT, "steps", FieldType.TEXT)));
        assertThat(f.memoryTurns().prepare(next, "7").targets()).isEmpty();
    }

    @Test void personalApiCannotBeUsedToChangePublicMemoryOrPlatformPolicy() {
        var controller = new com.iceeboot.framework.controller.agent.AgentMemoryController(settings, profiles, changes, f.store, f.memoryAuth);
        assertThatThrownBy(() -> controller.edit(AGENT, id, "city", new MemoryRequest.FieldDTO(0, "任意值")))
                .isInstanceOf(com.iceeboot.common.exception.IceeBootException.class);
        assertThatThrownBy(() -> controller.review(AGENT, id, 1, new MemoryRequest.ReviewDTO(true)))
                .isInstanceOf(com.iceeboot.common.exception.IceeBootException.class);
        assertThatThrownBy(() -> controller.policy(USER, id, new MemoryRequest.PolicyDTO(0, true, false,
                "跨智能体", Map.of("city", FieldType.TEXT))))
                .isInstanceOf(com.iceeboot.common.exception.IceeBootException.class);
        assertThat(settings.rule(USER, id).revision()).isZero();
    }

    @Test void administratorEditsTargetUserWithoutMergingOwnersAndAuditsTheActualActor() {
        enable(USER);
        profiles.editUser("7", "1", "language", "Java", 0);
        assertThat(profiles.view(USER, 0, "7").values()).containsEntry("language", "Java");
        assertThat(profiles.view(USER, 0, "1").values()).isEmpty();
        assertThat(profiles.view(USER, 0, "8").values()).isEmpty();
        assertThat(f.jdbc.queryForObject("SELECT actor_user_id FROM t_agent_memory_change", String.class)).isEqualTo("1");
        assertThat(f.jdbc.queryForObject("SELECT origin FROM t_agent_memory_change", String.class)).isEqualTo("ADMIN");
        assertThat(f.jdbc.queryForObject("SELECT source_user_id FROM t_agent_memory_update_job", String.class)).isEqualTo("7");
        long revision = profiles.view(USER, 0, "7").revision();
        profiles.editUser("7", "1", "language", null, revision);
        assertThat(profiles.view(USER, 0, "7").forgottenFields()).contains("language");
        assertThat(profiles.view(USER, 0, "7").values()).isEmpty();
        assertThatThrownBy(() -> profiles.editUser("7", "1", "language", "Python", revision))
                .hasMessage(com.iceeboot.common.constant.ResponseMessage.Agent.MEMORY_CHANGED);
    }

    @Test void administratorReviewsOnlyTheSelectedUsersCandidatesAndRecordsReviewer() {
        settings.save(USER, 0, new MemoryRequest.PolicyDTO(0, true, true, "提取明确偏好", Map.of("language", FieldType.TEXT)));
        settings.share("7", id, new MemoryRequest.GrantDTO(0, Set.of("language"), Set.of("language")));
        f.publish(agent);
        update(USER, "language", "Java", "我使用 Java", "general_profile_review");
        var pending = changes.pending(USER, 0, "7");
        assertThat(pending).hasSize(1);
        assertThatThrownBy(() -> changes.reviewUser("8", "1", pending.getFirst().id(), true))
                .hasMessage(com.iceeboot.common.constant.ResponseMessage.Agent.PERMISSION_DENIED);
        assertThat(changes.reviewUser("7", "1", pending.getFirst().id(), true)).isTrue();
        assertThat(profiles.view(USER, 0, "7").values()).containsEntry("language", "Java");
        assertThat(profiles.view(USER, 0, "8").values()).isEmpty();
        assertThat(f.jdbc.queryForObject("SELECT reviewer_user_id FROM t_agent_memory_change WHERE id=?", String.class, pending.getFirst().id())).isEqualTo("1");
    }

    @Test void administratorUsingTheUserManagementEndpointIsAuditedEvenWhenEditingOwnProfile() {
        enable(USER);
        profiles.editUser("1", "1", "language", "Java", 0);
        assertThat(f.jdbc.queryForObject("SELECT origin FROM t_agent_memory_change", String.class)).isEqualTo("ADMIN");
    }

    @Test void staleLeaseCannotCommitAndScheduledInputDoesNotBecomeEvidence() {
        enable(AGENT_USER);
        var release = f.publish(agent);
        reply("收到");
        chat.invoke("memory", new InvokeRequest("调度任务", "schedule"), new Caller("7", null));
        assertThat(jobs.next(System.currentTimeMillis())).isNull();
        legacyQueued(release, "one", "我使用 Java");
        long job = jobs.next(100);
        assertThat(jobs.claim(job, 100, 101, "a", "first")).isOne();
        assertThat(jobs.claim(job, 102, 110, "b", "second")).isOne();
        var result = new Extraction(List.of(new Suggestion(AGENT_USER, "language", "Java", "我使用 Java")));
        changes.complete(job, 1, result);
        assertThat(profiles.view(AGENT_USER, id, "7").values()).isEmpty();
        changes.complete(job, 2, result);
        changes.complete(job, 2, result);
        assertThat(f.jdbc.queryForObject("SELECT COUNT(*) FROM t_agent_memory_change", Long.class)).isOne();
    }
    @Test void commandsUseTheAuthenticatedUtteranceAndReturnReceiptsWithoutValues() {
        enable(AGENT_USER);
        f.publish(agent);
        when(f.memoryAuth.hasUserPermissions(7L, List.of("ai:memory:edit:api"), true)).thenReturn(true);
        when(f.memoryAuth.hasUserPermissions(7L, List.of("ai:memory:forget:api"), true)).thenReturn(true);
        chat("把我的城市改为成都", "correct");
        assertThat(profiles.view(AGENT_USER, id, "7").values()).containsEntry("city", "成都");
        var run = f.conversations().messages(id, "7", "correct", Long.MAX_VALUE).getFirst().getRunId();
        var events = f.conversations().progress(id, "7", "correct", run).stream()
                .filter(e -> e.type() == com.iceeboot.framework.enums.agent.AgentProgressType.MEMORY).toList();
        assertThat(events).extracting(AgentProgress::title).contains("已纠正 · city", "本次召回 1 项长期记忆");
        assertThat(events.toString()).doesNotContain("成都");
        chat("如果我说「忘记我的城市」会怎么样？", "question");
        assertThat(profiles.view(AGENT_USER, id, "7").values()).containsEntry("city", "成都");
        chat("忘记我的城市", "forget");
        assertThat(profiles.view(AGENT_USER, id, "7").forgottenFields()).contains("city");
        assertThat(profiles.view(AGENT_USER, id, "8").forgottenFields()).isEmpty();
    }

    @Test void relatedEntitiesNeedDirectEvidenceAndStayWithinOneOwnerAndRelease() {
        var fields = Map.of("city", FieldType.TEXT);
        settings.save(AGENT_USER, id, new MemoryRequest.PolicyDTO(0, true, false, "记录用户提供的居住地", fields, true));
        var release = f.publish(agent);
        String quote = "我的女儿小禾住在成都";
        chat(quote, "entity");
        var run = f.conversations().messages(id, "7", "entity", Long.MAX_VALUE).getFirst().getRunId();
        var turns = f.memoryTurns();
        turns.rememberEntity(release, "7", "entity", run, "小禾", "女儿", "city", "成都", quote);
        assertThatThrownBy(() -> turns.rememberEntity(release, "8", "entity", run, "小禾", "女儿", "city", "成都", quote));
        assertThatThrownBy(() -> turns.rememberEntity(release, "7", "entity", run, "小禾", "女儿", "city", "上海", quote));
        assertThat(turns.read(release, "7", "我的女儿住在哪里").context()).contains("成都");
        assertThat(turns.read(release, "7", "今天天气如何").context()).doesNotContain("成都");
        assertThat(turns.read(release, "8", "小禾").count()).isZero();
        assertThat(profiles.view(AGENT_USER, id, "7").values()).isEmpty();
        when(f.memoryAuth.hasUserPermissions(7L, List.of("ai:memory:forget:api"), true)).thenReturn(true);
        chat("忘记实体 小禾", "forget_entity");
        assertThat(turns.read(release, "7", "小禾").count()).isZero();
        assertThatThrownBy(() -> turns.rememberEntity(release, "7", "entity", run, "小禾", "女儿", "city", "成都", quote));
        settings.save(AGENT_USER, id, new MemoryRequest.PolicyDTO(1, true, false, "记录用户提供的居住地", fields, false));
        assertThatThrownBy(() -> turns.rememberEntity(release, "7", "entity", run, "小禾", "女儿", "city", "成都", quote));
    }

    @Test void promotionOnlyPublishesAnUnchangedSavedDraftAndTracksItsSource() {
        enable(AGENT);
        var release = f.publish(agent);
        profiles.edit(AGENT, id, "1", "language", "Java", 0);
        String title = "编译环境";
        String body = "使用 JDK 21";
        var draft = new MemoryRequest.KnowledgeDTO(2, title, body, false);
        assertThatThrownBy(() -> profiles.knowledge(id, "1", "language", new MemoryRequest.KnowledgeDTO(2, title, body, true)));
        profiles.knowledge(id, "1", "language", draft);
        assertThat(f.memoryTurns().read(release, "8", title).context()).doesNotContain(body);
        assertThatThrownBy(() -> profiles.knowledge(id, "1", "language", new MemoryRequest.KnowledgeDTO(3, title, "改写", true)));
        profiles.knowledge(id, "1", "language", new MemoryRequest.KnowledgeDTO(3, title, body, true));
        assertThat(f.memoryTurns().read(release, "8", title).context()).contains(body);
        profiles.edit(AGENT, id, "1", "language", "Kotlin", 4);
        assertThat(f.memoryTurns().read(release, "8", title).context()).doesNotContain(body);
    }

    @Test void missedToolCallQueuesOnlyAuthorizedFieldsAndSupportsHistoricalRecall() {
        settings.save(AGENT_USER, id, new MemoryRequest.PolicyDTO(0, true, false, "记录城市", Map.of("city", FieldType.TEXT),
                false, true, Map.of("city", 2)));
        var release = f.publish(agent);
        chat("我以前住成都，现在住杭州", "move");
        assertThat(f.conversations().messages(id, "7", "move", Long.MAX_VALUE).getLast().getExtractionStatus()).isEqualTo("PENDING");
        assertThat(jobs.next(System.currentTimeMillis())).isNotNull();
        reply(f.store.json(new Extraction(List.of(new Suggestion(AGENT_USER, "city", "杭州", "现在住杭州", "成都", "以前住成都")))));
        worker.poll();
        var receipt = f.conversations().messages(id, "7", "move", Long.MAX_VALUE).getLast();
        assertThat(receipt.getExtractionStatus()).isEqualTo("SUCCEEDED");
        assertThat(receipt.isExtractionApplied()).isTrue();
        var turns = f.memoryTurns();
        assertThat(turns.read(release, "7", "我现在的城市").context()).contains("杭州").doesNotContain("成都");
        assertThat(turns.read(release, "7", "我以前的城市").context()).contains("成都");
        assertThat(turns.read(release, "8", "我以前的城市").count()).isZero();
        var detail = profiles.view(AGENT_USER, id, "7").details().get("city");
        assertThat(detail.source().session()).isEqualTo("move");
        assertThat(detail.source().quote()).isEqualTo("现在住杭州");
        assertThat(detail.expiresAt()).isGreaterThan(System.currentTimeMillis());
        assertThat(turns.read(release, "7", "城市").matches()).anyMatch(line -> line.contains("city") && line.contains("匹配"));
        var row = f.mapper(AgentMemoryMapper.class).profile("AGENT_USER", id, "7");
        var doc = new AgentJsonCodec(f.json).read(f.secrets.decrypt(row.getProfileCiphertext()), Document.class);
        doc.expiresAt().put("city", 1L);
        f.mapper(AgentMemoryMapper.class).replace(row.getId(), row.getRevision(), f.secrets.encrypt(f.store.json(doc)), 0);
        assertThat(turns.read(release, "7", "以前住哪里").count()).isZero();
        assertThat(profiles.view(AGENT_USER, id, "7").details().get("city").archived()).isTrue();
    }

    @Test void explicitOptOutSkipsBothExtractionPaths() {
        settings.save(AGENT_USER, id, new MemoryRequest.PolicyDTO(0, true, false, "记录城市",
                Map.of("city", FieldType.TEXT), false, true, Map.of()));
        var release = f.publish(agent);
        String text = "我住在杭州，请不要保存这条信息";
        chat(text, "private");
        assertThat(jobs.next(System.currentTimeMillis())).isNull();
        String run = f.conversations().messages(id, "7", "private", Long.MAX_VALUE).getLast().getRunId();
        assertThatThrownBy(() -> f.memoryTurns().update(release, "7", "private", run,
                new Suggestion(AGENT_USER, "city", "杭州", "我住在杭州"))).isInstanceOf(RuntimeException.class);
        assertThat(profiles.view(AGENT_USER, id, "7").values()).isEmpty();
    }

    @Test void queuedSourceCannotRestoreForgottenField() {
        settings.save(AGENT_USER, id, new MemoryRequest.PolicyDTO(0, true, false, "提取语言",
                Map.of("language", FieldType.TEXT), false, true, Map.of()));
        f.publish(agent);
        chat("我使用 Java", "missed");
        var before = profiles.view(AGENT_USER, id, "7");
        profiles.edit(AGENT_USER, id, "7", "language", null, before.revision());
        extract(AGENT_USER);
        assertThat(profiles.view(AGENT_USER, id, "7").values()).isEmpty();
        assertThat(profiles.view(AGENT_USER, id, "7").forgottenFields()).contains("language");
    }

    @Test void namesakesAreIndependentAndAnUnambiguousAliasWorksAcrossSessions() {
        var fields = Map.of("city", FieldType.TEXT);
        settings.save(AGENT_USER, id, new MemoryRequest.PolicyDTO(0,true,false,"记录居住地",fields,true));
        var release = f.publish(agent);
        var turns = f.memoryTurns();
        for (var pair : Map.of("女儿","成都","同事","北京").entrySet()) {
            String text = "我的" + pair.getKey() + "小禾住在" + pair.getValue();
            chat(text, "people");
            String run = f.conversations().messages(id,"7","people",Long.MAX_VALUE).getLast().getRunId();
            turns.rememberEntity(release, "7", "people", run, "小禾", pair.getKey(), "city", pair.getValue(), text);
        }
        chat("我的女儿小禾也叫果果", "alias");
        String run = f.conversations().messages(id,"7","alias",Long.MAX_VALUE).getLast().getRunId();
        turns.alias(release,"7","alias",run,"小禾","女儿","果果","我的女儿小禾也叫果果");
        assertThat(turns.read(release,"7","果果住在哪儿").context()).contains("成都").doesNotContain("北京");
        assertThat(turns.read(release,"8","果果住在哪儿").count()).isZero();
        var entities = profiles.view(AGENT_USER,id,"7").entities();
        assertThat(entities.stream().map(e -> e.id()).distinct()).hasSize(2);
        when(f.memoryAuth.hasUserPermissions(7L,List.of("ai:memory:forget:api"),true)).thenReturn(true);
        assertThatThrownBy(() -> chat("忘记实体 小禾","ambiguous"));
        assertThat(profiles.view(AGENT_USER,id,"7").entities()).hasSize(2);
        chat("忘记实体 果果","unique");
        assertThat(profiles.view(AGENT_USER,id,"7").entities()).singleElement().satisfies(e -> assertThat(e.relation()).isEqualTo("同事"));
    }
}
