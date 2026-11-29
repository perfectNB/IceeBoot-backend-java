package com.iceeboot.framework.service.agent.memory;

import com.iceeboot.framework.enums.agent.MemoryScope;
import com.iceeboot.framework.model.agent.PublishedAgent;
import com.iceeboot.framework.model.agent.memory.MemoryData.*;
import com.iceeboot.framework.service.agent.support.AgentJsonCodec;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Service
@RequiredArgsConstructor
public class MemoryCandidateReader {
    private static final int MAX_CONTEXT_CHARS = 6000;
    private final MemoryProfileService profiles;
    private final MemorySettingsService settings;
    private final AgentJsonCodec json;

    @Transactional(readOnly = true)
    public Turn prepare(PublishedAgent release, String user, MemorySelection selection) {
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
            long now = System.currentTimeMillis();
            values.keySet().removeIf(field -> doc.expired(field, now));
            if (selection != null) {
                values.forEach((key, value) -> selection.field(scope, key, value));
                for (String key : values.keySet())
                    selection.previous(scope, key, doc.history().getOrDefault(key, List.of()));
                if (scope == MemoryScope.AGENT_USER && rule.entitiesEnabled() && live.entitiesEnabled()) {
                    for (var entry : doc.entities().entrySet()) {
                        var fact = entry.getValue();
                        if (fact.active(now) && readable.contains(fact.field()))
                            selection.entity(entry.getKey(), fact.name(), fact.relation(), fact.field(), fact.value(), MemoryEntities.aliases(doc, fact));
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
}
