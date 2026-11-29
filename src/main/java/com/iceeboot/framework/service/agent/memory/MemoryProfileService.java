package com.iceeboot.framework.service.agent.memory;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.entity.agent.*;
import com.iceeboot.framework.dto.update.agent.MemoryRequest;
import com.iceeboot.framework.enums.agent.MemoryScope;
import com.iceeboot.framework.mapper.agent.*;
import com.iceeboot.framework.model.agent.memory.MemoryData.*;
import com.iceeboot.framework.service.agent.security.AgentSecrets;
import com.iceeboot.framework.service.agent.support.AgentJsonCodec;
import com.iceeboot.framework.vo.agent.MemoryView;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Service
@RequiredArgsConstructor
public class MemoryProfileService {
    private final AgentMemoryMapper profiles;
    private final AgentMemoryJobMapper jobs;
    private final MemorySettingsService settings;
    private final AgentJsonCodec json;
    private final AgentSecrets secrets;

    MemoryProfileDO find(MemoryScope scope, long agent, String user) {
        return profiles.profile(scope.name(), scope.policyAgent(agent), scope.owner(user));
    }

    MemoryProfileDO ensure(MemoryScope scope, long agent, String user) {
        MemoryProfileDO row = find(scope, agent, user);
        if (row != null) return row;
        profiles.ensureProfile(scope.name(), scope.policyAgent(agent), scope.owner(user), encrypt(new Document()));
        return profiles.current(scope.name(), scope.policyAgent(agent), scope.owner(user));
    }

    Document document(MemoryProfileDO row) {
        return json.read(secrets.decrypt(row.getProfileCiphertext()), Document.class);
    }

    String encrypt(Object value) {
        return secrets.encrypt(json.json(value));
    }

    public MemoryView.Profile view(MemoryScope scope, long agent, String user) {
        var row = find(scope, agent, user);
        if (row == null) return new MemoryView.Profile(0, Map.of(), settings.rule(scope, agent).fields(), Set.of());
        Document data = document(row);
        long now = System.currentTimeMillis();
        var rule = settings.rule(scope, agent);
        var entities = rule.entitiesEnabled() ? data.entities().values().stream()
                .filter(f -> f.active(now) && rule.fields().containsKey(f.field()))
                .map(f -> new MemoryView.Entity(f.name(), f.relation(), f.field(), f.value(), MemoryEntities.id(f), MemoryEntities.aliases(data, f))).toList() : List.<MemoryView.Entity>of();
        var knowledge = new LinkedHashMap<String, MemoryView.Article>();
        data.knowledge().forEach((field, note) -> {
            if (!data.expired(field, now) && Objects.equals(data.values().get(field), note.sourceValue()))
                knowledge.put(field, new MemoryView.Article(note.title(), note.body(), note.published()));
        });
        return new MemoryView.Profile(row.getRevision(), data.values(), rule.fields(), data.forgotten(), entities, knowledge, MemoryTimeline.details(data, scope != MemoryScope.AGENT, now));
    }

    /** 由用户操作触发。null 表示永久忽略该字段，只有用户手动填写才能恢复。 */
    @Transactional
    public void edit(MemoryScope scope, long agent, String user, String field, String value, long revision) {
        editOwned(scope, agent, user, user, field, value, revision, scope == MemoryScope.AGENT);
    }

    /** 管理员修改指定用户，画像归属与操作人分别记录。 */
    @Transactional
    public void editUser(String owner, String actor, String field, String value, long revision) {
        editOwned(MemoryScope.USER, 0, owner, actor, field, value, revision, true);
    }

    private void editOwned(MemoryScope scope, long agent, String user, String actor, String field, String value, long revision, boolean administrative) {
        Rule policy = settings.rule(scope, agent);
        FieldType type = policy.fields().get(field);
        if (type == null || (value != null && !validValue(type, value)))
            throw new IceeBootException(ResponseMessage.Agent.MEMORY_VALUE_INVALID);
        MemoryProfileDO before = find(scope, agent, user);
        MemorySettingsService.checkRevision((before == null ? 0 : before.getRevision()) == revision);
        MemoryProfileDO row = ensure(scope, agent, user);
        if (before == null) MemorySettingsService.checkRevision(row.getRevision() == 1);
        Document data = document(row);
        applyField(row, data, policy, user, actor, field, value, new Evidence(0, "手动设置"), administrative);
    }

    void editInTurn(Rule rule, String user, String field, String value, Source source, String session) {
        if (value != null && !validValue(rule.fields().get(field), value)) throw invalid();
        var owner = ensure(rule.scope(), rule.agentId(), user);
        var row = profiles.lockProfile(owner.getId());
        MemorySettingsService.checkRevision("ACTIVE".equals(row.getStatus())
                && Objects.equals(profiles.lockPolicy(rule.scope().name(), rule.agentId()), rule.revision()));
        var data = document(row);
        var previous = data.evidence().get(field);
        if (previous != null && previous.messageId() > source.messageId()) throw invalid();
        if (value == null && data.forgotten().contains(field)) return;
        applyField(row, data, rule, user, user, field, value, new Evidence(source.messageId(), source.text(), session, System.currentTimeMillis()), false);
    }

    private void applyField(MemoryProfileDO row, Document data, Rule policy, String user, String actor,
                            String field, String value, Evidence evidence, boolean administrative) {
        if (value == null) {
            data.values().remove(field);
            data.evidence().remove(field);
            data.forgotten().add(field);
        } else {
            data.values().put(field, value);
            data.evidence().put(field, evidence);
            data.forgotten().remove(field);
        }
        data.knowledge().remove(field);
        persistEdit(row, data, policy, user, actor, field,
                value == null ? Map.of("forget", field) : Map.of(field, value), value == null, administrative);
    }

    @Transactional
    public void knowledge(long agent, String actor, String field, MemoryRequest.KnowledgeDTO request) {
        var row = profiles.current(MemoryScope.AGENT.name(), agent, "");
        if (row == null || !"ACTIVE".equals(row.getStatus())) throw invalid();
        MemorySettingsService.checkRevision(row.getRevision() == request.revision());
        Rule policy = settings.rule(MemoryScope.AGENT, agent);
        Document data = document(row);
        String source = data.values().get(field);
        if (!policy.enabled() || !policy.fields().containsKey(field) || source == null || data.expired(field, System.currentTimeMillis()) || data.forgotten().contains(field)) throw invalid();
        var draft = new Knowledge(request.title().strip(), request.body().strip(), source, false);
        if (request.publish() && !draft.equals(data.knowledge().get(field))) throw invalid();
        var note = new Knowledge(draft.title(), draft.body(), source, request.publish());
        data.knowledge().put(field, note);
        persistEdit(row, data, policy, actor, actor, field, Map.of("knowledge", field, "published", note.published()), false, true);
    }

    private String entityDigest(String name) {
        return org.apache.commons.codec.digest.DigestUtils.sha256Hex(name);
    }

    boolean forgetEntity(long agent, String user, String name, Rule rule) {
        var row = profiles.current(MemoryScope.AGENT_USER.name(), agent, user);
        if (row == null) return false;
        MemorySettingsService.checkRevision("ACTIVE".equals(row.getStatus())
                && Objects.equals(profiles.lockPolicy(rule.scope().name(), agent), rule.revision()));
        var data = document(row);
        var match = MemoryEntities.resolve(data, name, null);
        if (match.isEmpty()) return false;
        String id = MemoryEntities.id(match.get());
        data.entities().values().removeIf(fact -> MemoryEntities.id(fact).equals(id));
        for (String alias : data.aliases().getOrDefault(id, Set.of()))
            data.forgottenEntities().add(entityDigest(alias + "\0" + match.get().relation()));
        data.aliases().remove(id);
        data.forgottenEntities().add(id);
        persistEdit(row, data, rule, user, user, "entity", Map.of("forgetEntity", true), true, false);
        return true;
    }

    void alias(Rule rule, String user, String name, String relation, String alias, String reference) {
        var row = profiles.current(rule.scope().name(), rule.agentId(), user);
        if (row == null || !"ACTIVE".equals(row.getStatus())) throw invalid();
        MemorySettingsService.checkRevision(Objects.equals(profiles.lockPolicy(rule.scope().name(), rule.agentId()), rule.revision()));
        var data = document(row);
        var fact = MemoryEntities.resolve(data, name, relation).orElseThrow(MemoryProfileService::invalid);
        if (reference == null || !reference.contains(name) || !fact.active(System.currentTimeMillis())) throw invalid();
        var mentioned = data.entities().values().stream().filter(e -> e.active(System.currentTimeMillis()) && reference.contains(e.name())).toList();
        boolean specific = mentioned.stream().anyMatch(e -> reference.contains(e.relation()));
        var identities = mentioned.stream().filter(e -> !specific || reference.contains(e.relation()))
                .map(MemoryEntities::id).distinct().toList();
        if (!identities.equals(List.of(MemoryEntities.id(fact)))) throw invalid();
        var other = MemoryEntities.resolve(data, alias, relation);
        if (other.isPresent() && !MemoryEntities.id(other.get()).equals(MemoryEntities.id(fact))) throw invalid();
        var aliases = data.aliases().computeIfAbsent(MemoryEntities.id(fact), ignored -> new LinkedHashSet<>());
        if (aliases.contains(alias) || alias.equals(fact.name())) return;
        if (aliases.size() >= 16) throw invalid();
        aliases.add(alias);
        persistEdit(row, data, rule, user, user, "alias", Map.of("entityId", MemoryEntities.id(fact), "alias", alias), false, false);
    }

    void saveEntity(Rule rule, long agent, String user, String session, String run, String release, EntityFact fact) {
        var created = ensure(MemoryScope.AGENT_USER, agent, user);
        var row = profiles.lockProfile(created.getId());
        MemorySettingsService.checkRevision(Objects.equals(profiles.lockPolicy(rule.scope().name(), agent), rule.revision()));
        if (!"ACTIVE".equals(row.getStatus())) throw invalid();
        var data = document(row);
        var canonical = MemoryEntities.resolve(data, fact.name(), fact.relation());
        if (canonical.isPresent()) fact = new EntityFact(canonical.get().name(), fact.relation(), fact.field(), fact.value(), fact.evidence(), fact.expiresAt());
        String key = json.json(List.of(fact.name(), fact.relation(), fact.field()));
        var prior = data.entities().get(key);
        if (data.forgottenEntities().contains(MemoryEntities.id(fact))
                || data.forgottenEntities().contains(entityDigest(fact.name() + "\0" + fact.relation()))
                || data.forgottenEntities().contains(entityDigest(fact.name())) || (prior == null && data.entities().size() >= 128)) throw invalid();
        if (prior != null && prior.evidence().messageId() == fact.evidence().messageId() && prior.value().equals(fact.value())) return;
        if (prior != null && prior.evidence().messageId() >= fact.evidence().messageId()) throw invalid();
        data.entities().put(key, fact);
        var job = new MemoryJobDO();
        String eventKey = json.json(List.of(run, "entity", key));
        job.setSourceRunId(UUID.nameUUIDFromBytes(eventKey.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString());
        job.setSourceAgentId(agent);
        job.setSourceUserId(user);
        job.setSourceSessionId(session);
        job.setSourceReleaseId(release);
        job.setRequestCiphertext(encrypt(fact.evidence()));
        job.setPolicySnapshotCiphertext(encrypt(rule));
        jobs.insert(job, "MODEL_TURN", "SUCCEEDED");
        var change = change(row, job.getId(), encrypt(Map.of("entity", fact)), encrypt(fact.evidence()));
        profiles.insertChange(change, "MODEL", user);
        write(row, data, false, change, user);
    }

    private static IceeBootException invalid() {
        return new IceeBootException(ResponseMessage.Agent.MEMORY_VALUE_INVALID);
    }

    private void persistEdit(MemoryProfileDO row, Document data, Rule policy, String user, String actor,
                             String field, Object patch, boolean forget, boolean administrative) {
        MemoryJobDO job = new MemoryJobDO();
        job.setSourceRunId(UUID.randomUUID().toString());
        job.setSourceAgentId(policy.agentId());
        job.setSourceUserId(user);
        job.setSourceSessionId("");
        job.setSourceReleaseId("");
        job.setRequestCiphertext(encrypt(List.of(field)));
        job.setPolicySnapshotCiphertext(encrypt(policy));
        jobs.insert(job, administrative ? "ADMIN_EDIT" : "USER_EDIT", "SUCCEEDED");
        var change = change(row, job.getId(), encrypt(patch), encrypt(List.of(field)));
        profiles.insertChange(change, administrative ? "ADMIN" : "USER", actor);
        write(row, data, forget, change, actor);
    }

    static boolean validValue(FieldType type, String value) {
        if (value == null || value.isBlank() || value.length() > 240) return false;
        return switch (type) {
            case TEXT -> true;
            case BOOLEAN -> value.equals("true") || value.equals("false");
            case NUMBER -> value.matches("-?(0|[1-9][0-9]{0,15})([.][0-9]{1,8})?");
        };
    }

    MemoryChangeDO change(MemoryProfileDO row, long jobId, String patch, String evidence) {
        var change = new MemoryChangeDO();
        change.setProfileId(row.getId());
        change.setJobId(jobId);
        change.setBaseRevision(row.getRevision());
        change.setBaseForgetEpoch(row.getForgetEpoch());
        change.setPatchCiphertext(patch);
        change.setEvidenceCiphertext(evidence);
        change.setStatus("PENDING");
        return change;
    }

    void write(MemoryProfileDO row, Document data, boolean forgot, MemoryChangeDO change, String actor) {
        MemoryTimeline.record(document(row), data, settings.rule(MemoryScope.valueOf(row.getScope()), row.getAgentId()), System.currentTimeMillis(), row.getRevision() + 1);
        data.knowledge().entrySet().removeIf(e -> !Objects.equals(data.values().get(e.getKey()), e.getValue().sourceValue()));
        MemorySettingsService.checkRevision(profiles.replace(row.getId(), row.getRevision(), encrypt(data), forgot ? 1 : 0) == 1);
        profiles.decide(change.getId(), "APPLIED", row.getRevision() + 1, actor, System.currentTimeMillis());
        profiles.expirePending(row.getId(), row.getRevision());
    }
}
