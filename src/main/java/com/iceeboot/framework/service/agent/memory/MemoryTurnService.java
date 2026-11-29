package com.iceeboot.framework.service.agent.memory;

import com.iceeboot.framework.model.agent.PublishedAgent;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.enums.agent.MemoryScope;
import com.iceeboot.framework.mapper.agent.*;
import com.iceeboot.framework.model.agent.memory.MemoryData.*;
import com.iceeboot.framework.service.agent.support.AgentJsonCodec;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Service
@RequiredArgsConstructor
public class MemoryTurnService {
    private static final int MAX_CONTEXT_CHARS = 6000;
    private final MemoryProfileService profiles;
    private final MemorySettingsService settings;
    private final MemoryChangeService changes;
    private final AgentConversationMapper messages;
    private final AgentJsonCodec json;

    private final com.iceeboot.framework.service.system.IAuthCacheService auth;

    public boolean enabled(PublishedAgent release, String user) {
        long agent = release.agent().id();
        for (Rule rule : release.memoryRules()) {
            if (rule.enabled() && settings.rule(rule.scope(), agent).enabled()) return true;
        }
        if (!settings.rule(MemoryScope.USER, agent).enabled()) return false;
        var grant = settings.grant(user, agent);
        return !grant.readFields().isEmpty() || !grant.writeFields().isEmpty();
    }

    @Transactional
    public Recall read(PublishedAgent release, String user, String question) {
        var selection = new MemorySelection(question);
        Turn turn = prepare(release, user, selection);
        var writable = new LinkedHashMap<MemoryScope, Object>();
        for (Target t : turn.targets()) {
            var fields = new TreeMap<>(t.rule().fields());
            fields.keySet().retainAll(t.writable());
            writable.put(t.rule().scope(), Map.of("fields", fields, "instructions", t.rule().prompt()));
        }
        var selected = selection.select(json);
        int count = selected.values().stream().mapToInt(Map::size).sum();
        return new Recall(json.json(Map.of("values", selected, "writable", writable)), count);
    }

    @Transactional
    public Turn prepare(PublishedAgent release, String user) {
        return prepare(release, user, null);
    }

    private Turn prepare(PublishedAgent release, String user, MemorySelection selection) {
        long agent = release.agent().id();
        var visible = new LinkedHashMap<MemoryScope, Map<String, String>>();
        var targets = new ArrayList<Target>();
        for (MemoryScope scope : MemoryScope.values()) {
            Rule live = settings.rule(scope, agent);
            if (!live.enabled()) continue;
            Rule rule = live;
            if (scope != MemoryScope.USER) {
                rule = release.memoryRules().stream().filter(item -> item.scope() == scope).findFirst().orElse(null);
                if (rule == null || !rule.enabled()) continue;
            }
            Set<String> readable = rule.fields().keySet();
            Set<String> writable = new LinkedHashSet<>(readable);
            long grantRevision = 0;
            if (scope == MemoryScope.USER) {
                var grant = settings.grant(user, agent);
                readable = grant.readFields();
                writable.retainAll(grant.writeFields());
                grantRevision = grant.revision();
            }
            if (readable.isEmpty() && writable.isEmpty()) continue;
            var row = profiles.find(scope, agent, user);
            if (row != null && !"ACTIVE".equals(row.getStatus())) continue;
            Document doc = row == null ? new Document() : profiles.document(row);
            var values = new LinkedHashMap<>(doc.values());
            values.keySet().retainAll(readable);
            values.keySet().retainAll(rule.fields().keySet());
            values.keySet().removeAll(doc.forgotten());
            if (selection != null) {
                values.forEach((key, value) -> selection.field(scope, key, value));
                if (scope == MemoryScope.AGENT_USER && rule.entitiesEnabled() && live.entitiesEnabled()) {
                    for (var entry : doc.entities().entrySet()) {
                        var fact = entry.getValue();
                        if (readable.contains(fact.field()))
                            selection.entity(entry.getKey(), fact.name(), fact.relation(), fact.field(), fact.value());
                    }
                }
                if (scope == MemoryScope.AGENT) doc.knowledge().forEach((field, note) -> {
                    if (note.published() && Objects.equals(values.get(field), note.sourceValue()))
                        selection.article(field, note.title(), note.body());
                });
            } else if (!values.isEmpty()) {
                // 优先保留专属偏好，其次为通用偏好，最后才是公共经验。
                var limited = new LinkedHashMap<String, String>();
                visible.put(scope, limited);
                for (var entry : values.entrySet()) {
                    limited.put(entry.getKey(), entry.getValue());
                    if (json.json(visible).length() > MAX_CONTEXT_CHARS) {
                        limited.remove(entry.getKey());
                        break;
                    }
                }
                if (limited.isEmpty()) visible.remove(scope);
            }
            writable.removeAll(doc.forgotten());
            if (!writable.isEmpty()) targets.add(new Target(rule, row == null ? 0 : row.getId(), row == null ? 0 : row.getRevision(),
                    row == null ? 0 : row.getForgetEpoch(), writable, grantRevision, live.revision()));
        }
        return new Turn(visible, targets);
    }

    private Source source(long agent, String user, String session, String run) {
        return messages.turn(agent, user, session, run).stream().filter(row -> "user".equals(row.getRole()))
                .findFirst().map(row -> new Source(row.getId(), row.getContent()))
                .orElseThrow(() -> new IceeBootException(ResponseMessage.Agent.PERMISSION_DENIED));
    }

    private Rule releasedPrivate(PublishedAgent release) {
        return release.memoryRules().stream().filter(r -> r.scope() == MemoryScope.AGENT_USER && r.enabled()).findFirst().orElse(null);
    }

    @Transactional
    public String command(PublishedAgent release, String user, String session, String run, String question) {
        var action = MemoryCommand.parse(question);
        if (action == null) return "";
        long agent = release.agent().id();
        var rule = releasedPrivate(release);
        var live = settings.rule(MemoryScope.AGENT_USER, agent);
        if (rule == null || !live.enabled()) return "";
        boolean forgetting = action.value() == null;
        String permission = forgetting ? "ai:memory:forget:api" : "ai:memory:edit:api";
        var message = source(agent, user, session, run);
        if (!auth.hasUserPermissions(Long.valueOf(user), List.of(permission), true)
                || !message.text().strip().equals(question.strip()))
            throw new IceeBootException(ResponseMessage.Agent.PERMISSION_DENIED);
        if (action.entity()) {
            boolean removed = profiles.forgetEntity(agent, user, action.target(), live);
            return removed ? "已忘记关联实体" : "没有此实体的记忆";
        }
        String field = MemorySelection.resolve(action.target(), rule.fields().keySet());
        if (field == null) return "没有可操作的画像字段";
        profiles.editInTurn(live, user, field, action.value(), message);
        return (forgetting ? "已忘记 · " : "已纠正 · ") + field;
    }

    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public String rememberEntity(PublishedAgent release, String user, String session, String run,
                                 String name, String relation, String field, String value, String quote) {
        long agent = release.agent().id();
        var rule = releasedPrivate(release);
        var live = settings.rule(MemoryScope.AGENT_USER, agent);
        if (rule == null || !rule.entitiesEnabled() || rule.reviewRequired() || !live.enabled() || !live.entitiesEnabled()
                || live.reviewRequired() || !rule.fields().containsKey(field))
            throw new IceeBootException(ResponseMessage.Agent.PERMISSION_DENIED);
        var message = source(agent, user, session, run);
        if (name.isBlank() || name.length() > 64 || relation.isBlank() || relation.length() > 64
                || !MemoryProfileService.validValue(rule.fields().get(field), value) || quote.length() > 400
                || !message.text().contains(quote) || !quote.contains(name) || !quote.contains(relation) || !quote.contains(value))
            throw new IceeBootException(ResponseMessage.Agent.MEMORY_VALUE_INVALID);
        profiles.saveEntity(live, agent, user, session, run, release.releaseId(), new EntityFact(name, relation, field, value, new Evidence(message.messageId(), quote)));
        return "已保存实体记忆";
    }

    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public String update(PublishedAgent release, String user, String session, String run, Suggestion update) {
        long agent = release.agent().id();
        Target target = prepare(release, user).targets().stream()
                .filter(t -> t.rule().scope() == update.scope() && t.writable().contains(update.field()))
                .findFirst().orElseThrow(() -> new IceeBootException(ResponseMessage.Agent.PERMISSION_DENIED));
        var message = messages.turn(agent, user, session, run).stream()
                .filter(row -> "user".equals(row.getRole())).findFirst()
                .orElseThrow(() -> new IceeBootException(ResponseMessage.Agent.PERMISSION_DENIED));
        if (target.profileId() == 0) {
            var row = profiles.ensure(update.scope(), agent, user);
            MemorySettingsService.checkRevision(row.getRevision() == 1);
            target = new Target(target.rule(), row.getId(), row.getRevision(), row.getForgetEpoch(),
                    target.writable(), target.grantRevision(), target.policyRevision());
        }
        return changes.applyToolUpdate(agent, user, session, release.releaseId(), run, target,
                new Source(message.getId(), message.getContent()), update);
    }
}
