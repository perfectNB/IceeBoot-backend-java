package com.iceeboot.framework.agent;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.framework.dto.create.agent.AgentSkillGithubDTO;
import com.iceeboot.framework.enums.agent.CapabilityKind;
import com.iceeboot.framework.mapper.agent.AgentSkillMapper;
import com.iceeboot.framework.model.agent.*;
import com.iceeboot.framework.service.agent.IAgentSkillImportService;
import com.iceeboot.framework.service.agent.convert.AgentApiConverter;
import com.iceeboot.framework.service.agent.impl.AgentSkillVersionServiceImpl;
import com.iceeboot.framework.service.agent.support.AgentJsonCodec;
import com.iceeboot.framework.service.agent.support.SkillArchiveParser;
import com.iceeboot.framework.vo.agent.AgentSkillDiffVO;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

import java.util.List;
import java.util.Map;

import static com.iceeboot.framework.agent.SkillImportTest.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 使用真实 H2、MyBatis 与发布事务验证技能和模型独立更新。
 * @author CodeIcee
 */
class AgentSkillVersionTest {
    private AgentFixture fixture;
    private AgentSkillVersionServiceImpl versions;
    private IAgentSkillImportService imports;
    private Capability report;

    /** 远端仓库归档使用模拟响应，其他读写均走真实服务。 */
    @BeforeEach
    void setUp() throws Exception {
        fixture = new AgentFixture();
        imports = mock(IAgentSkillImportService.class);
        versions = AgentFixture.transactional(new AgentSkillVersionServiceImpl(
                fixture.mapper(AgentSkillMapper.class), fixture.configs, fixture.store, imports,
                new AgentJsonCodec(fixture.json), new AgentApiConverter(fixture.json), fixture.jdbc),
                new DataSourceTransactionManager(fixture.jdbc.getDataSource()));
        report = save(null, "first", List.of());
    }

    /** 每个版本同时修改说明文件和脚本。 */
    private Capability save(Long id, String content, List<Long> tools) {
        return fixture.configs.saveCapability(new Capability(id, CapabilityKind.SKILL, "report", "报告", "分析", true,
                new SkillConfig(content, Map.of("scripts/run.py", content), tools), null, null, null));
    }

    /** 创建一个只引用指定技能的正式智能体。 */
    private PublishedAgent publish() {
        return fixture.publish(fixture.configs.saveAgent(fixture.draft("helper", fixture.model().id(),
                List.of(report.id()), List.of(), List.of(), List.of(), false, null)));
    }

    /** 历史可比对，相同内容去重，过期的恢复请求不能丢弃其他人的修改。 */
    @Test
    void savesRestoresAndComparesVersions() {
        save(report.id(), "second", List.of());
        save(report.id(), "second", List.of());
        assertThat(versions.history(report.id()).versions()).hasSize(2);
        assertThat(versions.diff(report.id(), 1, 2).changes()).extracting(AgentSkillDiffVO.Change::path)
                .containsExactly("SKILL.md", "资源/scripts/run.py");
        assertThatThrownBy(() -> versions.restore(report.id(), 1, 1)).hasMessage(ResponseMessage.Agent.SKILL_VERSION_STALE);
        assertThat(versions.restore(report.id(), 1, 2).getContent()).isEqualTo("first");
        assertThat(versions.history(report.id()).versions()).hasSize(3);
        assertThat(versions.diff(report.id(), 1, 3).changes()).isEmpty();
        assertThatThrownBy(() -> versions.diff(report.id(), 1, 8)).hasMessage(ResponseMessage.Agent.SKILL_VERSION_MISSING);
    }

    /** 旧技能第一次变更前仍能恢复存量内容。 */
    @Test
    void preservesLegacyBaseline() {
        fixture.jdbc.update("DELETE FROM t_agent_skill_version WHERE skill_id=?", report.id());
        assertThat(versions.history(report.id()).versions().getFirst().version()).isEqualTo(1);
        assertThat(versions.diff(report.id(), 1, 1).changes()).isEmpty();
        save(report.id(), "second", List.of());
        assertThat(versions.restore(report.id(), 1, 2).getContent()).isEqualTo("first");
    }

    /** 草稿已移除挂载且提示词不同，单项发布仍沿用原正式版，父级引用保持固定。 */
    @Test
    void updatesOnlyChosenBindingWithoutPromotingDraft() {
        var active = publish();
        long id = active.agent().id();
        fixture.publish(fixture.configs.saveAgent(fixture.draft("parent", active.model().id(), List.of(),
                List.of(), List.of(), List.of(id), false, null)));
        fixture.jdbc.update("UPDATE t_agent_definition SET prompt='draft',skill_ids_json='[]' WHERE id=?", id);
        var changed = save(report.id(), "second", List.of());
        var refs = versions.history(report.id()).references();
        assertThat(refs).hasSize(2);
        assertThat(refs.getFirst().direct()).isTrue();
        assertThat(refs.getFirst().skillVersion()).isEqualTo(1);
        assertThat(refs.getFirst().draft()).isFalse();
        assertThat(refs.getLast().indirect()).isTrue();
        var patch = versions.publishSkill(id, active.releaseId(), report.id(), 2, "1");
        var updated = fixture.store.release(patch.getId());
        assertThat(versions.history(report.id()).references().getFirst().skillVersion()).isEqualTo(2);
        assertThat(updated.agent()).isEqualTo(active.agent());
        assertThat(updated.capabilities()).containsExactly(changed);
        assertThat(fixture.store.release(active.releaseId()).capabilities()).containsExactly(report);
        assertThatThrownBy(() -> versions.publishSkill(id, active.releaseId(), report.id(), 1, "1"))
                .hasMessage(ResponseMessage.Agent.RELEASE_STALE);
        var restored = versions.publishSkill(id, patch.getId(), report.id(), 1, "1");
        assertThat(fixture.store.release(restored.getId()).capabilities()).containsExactly(report);
        var nextModel = fixture.model();
        var modelPatch = versions.switchModel(id, restored.getId(), nextModel.id(), "1");
        var result = fixture.store.release(modelPatch.getId());
        assertThat(result.agent()).isEqualTo(active.agent().withModelConfigId(nextModel.id()));
        assertThat(result.model().id()).isEqualTo(nextModel.id());
        assertThat(result.capabilities()).containsExactly(report);
        assertThat(fixture.store.agent(id).draft().prompt()).isEqualTo("draft");
    }

    /** 新增工具必须完整发布，解绑时回收不再引用的原工具。 */
    @Test
    void refusesPrivilegeExpansionAndRemovesUnusedTools() {
        var http = fixture.http("upload", "https://example.invalid/tool");
        var active = publish();
        long id = active.agent().id();
        save(report.id(), "second", List.of(http.id()));
        assertThatThrownBy(() -> versions.publishSkill(id, active.releaseId(), report.id(), 2, "1"))
                .hasMessage(ResponseMessage.Agent.RELEASE_SKILL_EXTRA_TOOL);
        assertThat(fixture.store.agent(id).activeReleaseId()).isEqualTo(active.releaseId());
        var full = fixture.configs.publish(id, "1");
        var reduced = versions.publishSkill(id, full.id(), report.id(), 1, "1");
        assertThat(fixture.store.release(reduced.getId()).capabilities()).containsExactly(report);
        fixture.store.deleteCapability(report.id());
        assertThatThrownBy(() -> versions.switchModel(id, reduced.getId(), fixture.model().id(), "1"))
                .hasMessage(ResponseMessage.Agent.CAPABILITY_NOT_FOUND);
    }

    /** GitHub 目录身份独立于本地编码，检查不会自动覆盖技能。 */
    @Test
    void checksRemotePathWithoutMutatingLocalSkill() throws Exception {
        var parser = new SkillArchiveParser();
        var initial = parser.parse(zip(Map.of("org-hash/tool/SKILL.md", text("# local"))), "github.zip", null, true);
        var skill = dto(initial.getSkills().getFirst());
        skill.setCode("custom_name");
        var request = batch(skill);
        var source = new AgentSkillGithubDTO();
        source.setUrl("https://github.com/example/test");
        request.setGithub(source);
        request.setSourcePaths(Map.of("custom_name", initial.getSkills().getFirst().getSourcePath()));
        var id = fixture.skillImports().commit(request).getFirst().getId();
        assertThat(versions.history(id).githubUrl()).isEqualTo(source.getUrl());
        var remote = parser.parse(zip(Map.of("org-other/tool/SKILL.md", text("# remote"))), "github.zip", null, true);
        when(imports.previewGithub(source)).thenReturn(remote);
        var preview = versions.upstream(id);
        assertThat(preview.candidate().getCode()).isEqualTo("custom_name");
        assertThat(preview.candidate().getContent()).contains("remote");
        assertThat(fixture.store.capability(id).skill().content()).contains("local");
        source.setUrl("https://user:pass@example.invalid/path");
        skill.setCode("another");
        request.setSourcePaths(Map.of("another", "tool"));
        assertThatThrownBy(() -> fixture.skillImports().commit(request)).hasMessage(ResponseMessage.Agent.SKILL_IMPORT_GITHUB_URL);
    }
}
