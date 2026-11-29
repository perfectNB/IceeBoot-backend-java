package com.iceeboot.framework.service.agent.memory;

import com.iceeboot.framework.model.agent.memory.MemoryData.*;
import com.iceeboot.framework.vo.agent.MemoryView;
import java.time.Duration;
import java.util.*;

final class MemoryTimeline {
    private MemoryTimeline() {}

    static void record(Document before, Document after, Rule policy, long now, long revision) {
        for (String field : after.forgotten()) {
            after.fieldRevisions().put(field, revision);
            after.history().remove(field);
            after.expiresAt().remove(field);
        }
        after.values().forEach((field, value) -> {
            String prior = before.values().get(field);
            if (Objects.equals(prior, value) && Objects.equals(before.evidence().get(field), after.evidence().get(field))) return;
            after.fieldRevisions().put(field, revision);
            if (before.expired(field, now)) after.history().remove(field);
            if (prior != null && !Objects.equals(prior, value) && !before.expired(field, now)) {
                var history = after.history().computeIfAbsent(field, ignored -> new ArrayList<>());
                history.add(new PastFact(prior, before.evidence().get(field), now));
                if (history.size() > 16) history.removeFirst();
            }
            var proof = after.evidence().get(field);
            if (proof != null && proof.previousValue() != null && !proof.previousValue().equals(prior)) {
                var history = after.history().computeIfAbsent(field, ignored -> new ArrayList<>());
                history.add(new PastFact(proof.previousValue(),
                        new Evidence(proof.messageId(), proof.previousQuote(), proof.session(), proof.at()), now));
                if (history.size() > 16) history.removeFirst();
            }
            Integer days = policy.expiryDays().get(field);
            if (days == null) after.expiresAt().remove(field);
            else after.expiresAt().put(field, now + Duration.ofDays(days).toMillis());
        });
    }

    static Map<String, MemoryView.Detail> details(Document doc, boolean personal, long now) {
        var details = new LinkedHashMap<String, MemoryView.Detail>();
        doc.values().forEach((field, value) -> {
            var previous = doc.history().getOrDefault(field, List.of()).stream()
                    .map(f -> new MemoryView.Previous(f.value(), source(f.evidence(), personal), f.replacedAt())).toList();
            details.put(field, new MemoryView.Detail(source(doc.evidence().get(field), personal), previous,
                    doc.expiresAt().get(field), doc.expired(field, now)));
        });
        return details;
    }

    private static MemoryView.Source source(Evidence proof, boolean personal) {
        if (proof == null) return null;
        return new MemoryView.Source(personal ? proof.messageId() : 0, personal ? proof.session() : "",
                personal ? proof.quote() : "", proof.at());
    }
}
