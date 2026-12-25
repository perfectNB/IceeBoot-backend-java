package com.iceeboot.framework.service.agent.impl;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.dto.create.agent.AgentSkillGithubDTO;
import com.iceeboot.framework.enums.agent.CapabilityKind;
import com.iceeboot.framework.mapper.agent.AgentSkillMapper;
import com.iceeboot.framework.model.agent.*;
import com.iceeboot.framework.service.agent.*;
import com.iceeboot.framework.service.agent.convert.AgentApiConverter;
import com.iceeboot.framework.service.agent.support.AgentJsonCodec;
import com.iceeboot.framework.vo.agent.*;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/** 技能资源的归档、对比和发布共用正式快照校验。
 * @author CodeIcee
 */
@Service
@RequiredArgsConstructor
public class AgentSkillVersionServiceImpl implements IAgentSkillVersionService {
    private final AgentSkillMapper skillMapper;
    private final IAgentConfigurationService configurations;
    private final IAgentPersistenceService store;
    private final IAgentSkillImportService imports;
    private final AgentJsonCodec codec;
    private final AgentApiConverter converter;
    private final JdbcTemplate database;

    /** 统一验证技能身份，已删除的技能不能借历史接口重新使用。 */
    private Capability current(long id) {
        Capability skill = store.capability(id);
        if (skill.kind() != CapabilityKind.SKILL) throw new IceeBootException(ResponseMessage.Agent.SKILL_VERSION_MISSING);
        return skill;
    }

    /** 旧数据在首次变更前将当前内容视为第一版，纯查询不产生写操作。 */
    private Capability version(Capability current, int version) {
        String snapshot = skillMapper.snapshot(current.id(), version);
        if (snapshot == null) {
            if (version == 1 && skillMapper.versions(current.id()).isEmpty()) return current;
            throw new IceeBootException(ResponseMessage.Agent.SKILL_VERSION_MISSING);
        }
        Capability saved = codec.read(snapshot, Capability.class);
        if (saved.kind() != CapabilityKind.SKILL || !current.id().equals(saved.id()) || !current.code().equals(saved.code())) {
            throw new IceeBootException(ResponseMessage.Agent.SKILL_VERSION_MISSING);
        }
        return saved;
    }

    /** 一次读取候选草稿和正式快照，按技能 ID 复核直接与嵌套引用。 */
    @Override
    @Transactional(readOnly = true)
    public AgentSkillHistoryVO history(long id) {
        Capability skill = current(id);
        var versions = skillMapper.versions(id);
        if (versions.isEmpty()) {
            versions = List.of(new AgentSkillHistoryVO.Version(1, skillMapper.selectById(id).getUpdateTime()));
        }
        var references = new ArrayList<AgentSkillHistoryVO.Reference>();
        database.query("""
                SELECT a.id, a.name, a.code, a.skill_ids_json, a.active_release_id, r.version, r.snapshot_json
                FROM t_agent_definition a LEFT JOIN t_agent_release r
                    ON a.active_release_id=r.id AND r.agent_id=a.id AND r.del_flag=0
                WHERE a.del_flag=0 AND (a.skill_ids_json LIKE ? OR r.snapshot_json LIKE ?)
                ORDER BY a.id
                """, (RowCallbackHandler) row -> {
            boolean draft = codec.list(row.getString("skill_ids_json"), Long.class).contains(id);
            PublishedAgent published = codec.read(row.getString("snapshot_json"), PublishedAgent.class);
            boolean direct = false;
            boolean indirect = false;
            boolean latest = false;
            Integer skillVersion = null;
            if (published != null) {
                for (var item : published.capabilities()) {
                    if (!skill.id().equals(item.id()) || item.kind() != CapabilityKind.SKILL) continue;
                    direct = true;
                    skillVersion = item.skill().revision();
                    latest = skill.equals(item);
                    break;
                }
                indirect = published.children().stream().anyMatch(child -> references(child, id));
            }
            if (draft || direct || indirect) {
                references.add(new AgentSkillHistoryVO.Reference(row.getLong("id"), row.getString("code"),
                        row.getString("name"), draft, direct, indirect, row.getString("active_release_id"),
                        row.getInt("version"), skillVersion, latest));
            }
        }, "%" + id + "%", "%" + skill.code() + "%");
        AgentSkillOrigin origin = codec.read(skillMapper.source(id), AgentSkillOrigin.class);
        if (origin == null) return new AgentSkillHistoryVO(versions, references, null, null, null);
        return new AgentSkillHistoryVO(versions, references, origin.url(), origin.ref(), origin.sourcePath());
    }

    /** 仅跟随正式快照中固定的子版本，不用子智能体当前的草稿推测引用。 */
    private boolean references(PublishedAgent child, long id) {
        if (child.agent().skillIds() != null && child.agent().skillIds().contains(id)) return true;
        for (var next : child.children()) if (references(next, id)) return true;
        return false;
    }

    /** 两个版本必须属于同一技能。 */
    @Override
    @Transactional(readOnly = true)
    public AgentSkillDiffVO diff(long id, int from, int to) {
        var skill = current(id);
        return new AgentSkillDiffVO(compare(version(skill, from), version(skill, to)), null);
    }

    /** 仅比较技能数据，不展开工具定义或任何密钥。 */
    private List<AgentSkillDiffVO.Change> compare(Capability before, Capability after) {
        var changes = new ArrayList<AgentSkillDiffVO.Change>();
        change(changes, "名称", before.name(), after.name());
        change(changes, "说明", before.description(), after.description());
        change(changes, "启用", String.valueOf(before.enabled()), String.valueOf(after.enabled()));
        change(changes, "工具 ID", codec.json(before.skill().toolIds()), codec.json(after.skill().toolIds()));
        change(changes, "SKILL.md", before.skill().content(), after.skill().content());
        var paths = new TreeSet<>(before.skill().resources().keySet());
        paths.addAll(after.skill().resources().keySet());
        for (String path : paths) {
            change(changes, "资源/" + path, before.skill().resources().get(path), after.skill().resources().get(path));
        }
        return changes;
    }

    /** 保留新增、删除和修改的实际内容供用户核对。 */
    private void change(List<AgentSkillDiffVO.Change> changes, String field, String before, String after) {
        if (!Objects.equals(before, after)) changes.add(new AgentSkillDiffVO.Change(field, before, after));
    }

    /** 旧版恢复走正常保存校验，校验期间锁定当前技能避免覆盖并发修改。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public AgentSkillVO restore(long id, int version, int expectedVersion) {
        if (skillMapper.lockSkill(id) == null) throw new IceeBootException(ResponseMessage.Agent.SKILL_VERSION_MISSING);
        Integer latest = skillMapper.latestVersion(id);
        if (latest == null) latest = 1;
        if (latest != expectedVersion) throw new IceeBootException(409, ResponseMessage.Agent.SKILL_VERSION_STALE);
        var previous = version(current(id), version);
        return converter.skillVO(configurations.saveCapability(previous));
    }

    /** 远程检查只生成候选内容，保留本地编码、名称、启用状态和工具授权。 */
    @Override
    public AgentSkillDiffVO upstream(long id) {
        var skill = current(id);
        var origin = codec.read(skillMapper.source(id), AgentSkillOrigin.class);
        if (origin == null) throw new IceeBootException(ResponseMessage.Agent.SKILL_SOURCE_MISSING);
        var source = new AgentSkillGithubDTO();
        source.setUrl(origin.url());
        source.setRef(origin.ref());
        source.setPath(origin.path());
        var remote = imports.previewGithub(source).getSkills().stream()
                .filter(item -> origin.sourcePath().equals(item.getSourcePath())).findFirst()
                .orElseThrow(() -> new IceeBootException(ResponseMessage.Agent.SKILL_SOURCE_MISSING));
        var next = new Capability(id, CapabilityKind.SKILL, skill.code(), skill.name(), remote.getDescription(),
                skill.enabled(), new SkillConfig(remote.getContent(), remote.getResources(), skill.skill().toolIds()),
                null, null, null);
        return new AgentSkillDiffVO(compare(skill, next), converter.skillVO(next));
    }

    /** 先锁正式版本再读取技能历史，防止把新的正式版本覆盖成旧配置。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public AgentReleaseVO publishSkill(long agentId, String expectedReleaseId, long skillId, int version, String user) {
        store.lockAgent(agentId);
        var skill = version(current(skillId), version);
        return converter.convert(configurations.publishChange(agentId, expectedReleaseId, skill, null, user),
                AgentReleaseVO.class);
    }

    /** 仅允许传入后台已有模型 ID，不接受调用方直接提交密钥或模型配置。 */
    @Override
    public AgentReleaseVO switchModel(long agentId, String expectedReleaseId, long modelId, String user) {
        return converter.convert(configurations.publishChange(agentId, expectedReleaseId, null, modelId, user),
                AgentReleaseVO.class);
    }
}
