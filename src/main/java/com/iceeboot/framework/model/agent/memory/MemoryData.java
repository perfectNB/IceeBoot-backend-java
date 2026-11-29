package com.iceeboot.framework.model.agent.memory;

import com.iceeboot.framework.enums.agent.MemoryScope;
import java.util.*;

/** 字段名由画像策略定义。身份、版本和证据编号始终由服务端填写。 */
public final class MemoryData {
    private MemoryData() {}

    public enum FieldType { TEXT, NUMBER, BOOLEAN }

    public record Rule(MemoryScope scope, long agentId, long revision, boolean enabled,
                       boolean reviewRequired, String prompt, Map<String, FieldType> fields, boolean entitiesEnabled, boolean backgroundExtraction, Map<String,Integer> expiryDays) {
        public Rule { expiryDays = expiryDays == null ? Map.of() : Map.copyOf(expiryDays); }
    }

    public record Evidence(long messageId, String quote, String session, long at, String previousValue, String previousQuote) {
        public Evidence(long messageId, String quote, String session, long at) { this(messageId, quote, session, at, null, null); }
        public Evidence(long messageId, String quote) { this(messageId, quote, "", System.currentTimeMillis()); }
    }
    public record PastFact(String value, Evidence evidence, long replacedAt) {}
    public record EntityFact(String name, String relation, String field, String value, Evidence evidence, long expiresAt) {
        public boolean active(long now) { return expiresAt == 0 || expiresAt > now; }
    }
    public record Knowledge(String title, String body, String sourceValue, boolean published) {}
    public record Recall(String context, int count, List<String> matches, List<Target> extractionTargets) {}
    public record Document(Map<String, String> values, Map<String, Evidence> evidence,
                           Set<String> forgotten, Map<String, EntityFact> entities, Map<String, Knowledge> knowledge, Set<String> forgottenEntities,
                           Map<String,List<PastFact>> history, Map<String,Long> expiresAt, Map<String,Set<String>> aliases, Map<String,Long> fieldRevisions) {
        public Document {
            if (fieldRevisions == null) fieldRevisions = new LinkedHashMap<>();
            if (history == null) history = new LinkedHashMap<>();
            if (expiresAt == null) expiresAt = new LinkedHashMap<>();
            if (aliases == null) aliases = new LinkedHashMap<>();
            if (forgottenEntities == null) forgottenEntities = new LinkedHashSet<>();
            if (entities == null) entities = new LinkedHashMap<>();
            if (knowledge == null) knowledge = new LinkedHashMap<>();
        }
        public boolean expired(String field, long now) {
            return expiresAt.getOrDefault(field, Long.MAX_VALUE) <= now;
        }
        public Document() {
            this(new LinkedHashMap<>(), new LinkedHashMap<>(), new LinkedHashSet<>(), new LinkedHashMap<>(), new LinkedHashMap<>(), new LinkedHashSet<>(), null, null, null, null);
        }
    }

    public record Target(Rule rule, long profileId, long revision, long forgetEpoch,
                         Set<String> writable, long grantRevision, long policyRevision) {}
    public record Turn(Map<MemoryScope, Map<String, String>> values, List<Target> targets) {}

    public record Source(long messageId, String text, boolean background) {
        public Source(long messageId, String text) { this(messageId, text, false); }
    }
    public record Suggestion(MemoryScope scope, String field, String value, String quote, String previousValue, String previousQuote) {
        public Suggestion(MemoryScope scope, String field, String value, String quote) { this(scope, field, value, quote, null, null); }
    }
    public record Extraction(List<Suggestion> updates) {}
}
