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
    private final MemoryCandidateReader candidates;
    private final MemoryProfileService profiles;
    private final MemorySettingsService settings;
    private final MemoryChangeService changes;
    private final AgentConversationMapper messages;
    private final AgentJsonCodec json;
    private final MemoryVectorSearch vectors;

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

    public Recall read(PublishedAgent release, String user, String question) {
        var selection = new MemorySelection(question);
        Turn turn = candidates.prepare(release, user, selection);
        var writable = new LinkedHashMap<MemoryScope, Object>();
        for (Target t : turn.targets()) {
            var fields = new TreeMap<>(t.rule().fields());
            fields.keySet().retainAll(t.writable());
            writable.put(t.rule().scope(), Map.of("fields", fields, "instructions", t.rule().prompt()));
        }
        var selected = selection.select(json, vectors, release.agent().id() + "/" + user);
        int count = selected.values().stream().mapToInt(Map::size).sum();
        var background = turn.targets().stream().filter(t -> t.rule().backgroundExtraction()
                && settings.rule(t.rule().scope(), release.agent().id()).backgroundExtraction()).toList();
        return new Recall(json.json(Map.of("values", selected, "writable", writable)), count, selection.matches(), background);
    }

    public Turn prepare(PublishedAgent release, String user) {
        return candidates.prepare(release, user, null);
    }

    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public boolean enqueue(PublishedAgent release, String user, String session, String run, List<Target> targets,
                           Map<MemoryScope, Set<String>> handled, Map<MemoryScope, Integer> writes) {
        return changes.enqueue(release, user, session, run, source(release.agent().id(), user, session, run), targets, handled, writes);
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
        if (MemoryCommand.optsOut(question)) return "按用户要求，本轮不保存记忆";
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
        profiles.editInTurn(live, user, field, action.value(), message, session);
        return (forgetting ? "已忘记 · " : "已纠正 · ") + field;
    }

    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public String alias(PublishedAgent release, String user, String session, String run,
                        String name, String relation, String alias, String quote) {
        long agent = release.agent().id();
        var live = entityRule(release);
        var message = source(agent, user, session, run);
        if (alias.isBlank() || alias.length() > 64 || quote.isBlank() || quote.length() > 400
                || !message.text().contains(quote) || !quote.contains(alias) || name.equals(alias))
            throw new IceeBootException(ResponseMessage.Agent.MEMORY_VALUE_INVALID);
        String reference = quote;
        if (!quote.contains(name)) {
            if (!quote.matches("(?is).*(他|她|它|小名|昵称|nickname|also called).*"))
                throw new IceeBootException(ResponseMessage.Agent.MEMORY_VALUE_INVALID);
            reference = messages.previousUserText(agent, user, session, message.messageId());
        }
        profiles.alias(live, user, name, relation, alias, reference);
        return "已保存实体别名";
    }

    private Rule entityRule(PublishedAgent release) {
        var published = releasedPrivate(release);
        var live = settings.rule(MemoryScope.AGENT_USER, release.agent().id());
        if (published == null || !published.entitiesEnabled() || published.reviewRequired() || !live.enabled()
                || !live.entitiesEnabled() || live.reviewRequired())
            throw new IceeBootException(ResponseMessage.Agent.PERMISSION_DENIED);
        return live;
    }

    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public String rememberEntity(PublishedAgent release, String user, String session, String run,
                                 String name, String relation, String field, String value, String quote) {
        long agent = release.agent().id();
        var live = entityRule(release);
        var rule = releasedPrivate(release);
        if (!rule.fields().containsKey(field))
            throw new IceeBootException(ResponseMessage.Agent.PERMISSION_DENIED);
        var message = source(agent, user, session, run);
        if (name.isBlank() || name.length() > 64 || relation.isBlank() || relation.length() > 64
                || !MemoryProfileService.validValue(rule.fields().get(field), value) || quote.length() > 400
                || !message.text().contains(quote) || !quote.contains(name) || !quote.contains(relation) || !quote.contains(value))
            throw new IceeBootException(ResponseMessage.Agent.MEMORY_VALUE_INVALID);
        long now = System.currentTimeMillis();
        Integer days = live.expiryDays().get(field);
        long expiry = days == null ? 0 : now + java.time.Duration.ofDays(days).toMillis();
        profiles.saveEntity(live, agent, user, session, run, release.releaseId(), new EntityFact(name, relation, field, value,
                new Evidence(message.messageId(), quote, session, now), expiry));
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
