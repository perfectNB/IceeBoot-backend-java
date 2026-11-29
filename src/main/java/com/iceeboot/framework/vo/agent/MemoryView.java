package com.iceeboot.framework.vo.agent;

import com.iceeboot.framework.model.agent.memory.MemoryData.FieldType;
import java.util.*;

public final class MemoryView {
    private MemoryView() {}

    public record User(String userId, String username, String nickname, String status) {}
    public record Agent(long id, String name) {}
    public record Policy(long revision, boolean enabled, boolean reviewRequired, String prompt,
                         Map<String, FieldType> fields, boolean entitiesEnabled) {}
    public record Entity(String name, String relation, String field, String value) {}
    public record Article(String title, String body, boolean published) {}
    public record Profile(long revision, Map<String, String> values, Map<String, FieldType> fields, Set<String> forgottenFields,
                          List<Entity> entities, Map<String, Article> knowledge) {
        public Profile(long revision, Map<String,String> values, Map<String,FieldType> fields, Set<String> forgottenFields) {
            this(revision, values, fields, forgottenFields, List.of(), Map.of());
        }
    }
    public record SavedValues(Map<String, String> values, List<Entity> entities) {}
    public record Grant(long revision, Set<String> readFields, Set<String> writeFields, Set<String> availableFields) {}
    public record Candidate(long id, Map<String, String> values, Map<String, String> evidence) {}
}
