package com.iceeboot.framework.service.agent.memory;

import com.iceeboot.framework.enums.agent.MemoryScope;
import com.iceeboot.framework.service.agent.support.AgentJsonCodec;
import java.util.*;

/** 对单轮已获授权的记录排序。空查询保留普通画像的原有顺序。 */
final class MemorySelection {
    private static final Map<String, List<String>> ALIASES = Map.of(
            "name", List.of("姓名", "名字", "称呼", "叫什么", "叫做什么"),
            "city", List.of("城市", "居住地"), "language", List.of("语言"),
            "zodiac_sign", List.of("生肖"), "eight_characters", List.of("八字"),
            "sex", List.of("性别"), "primary_language", List.of("编程语言"));
    private record Entry(String group, String key, Object value, double score, String label, String reason, boolean fallback) {}
    private final List<String> matches = new ArrayList<>();
    List<String> matches() { return List.copyOf(matches); }
    private final String question;
    private final Set<String> terms = new LinkedHashSet<>();
    private final List<Entry> candidates = new ArrayList<>();

    MemorySelection(String question) {
        this.question = question.toLowerCase(Locale.ROOT);
        var words = java.util.regex.Pattern.compile("[a-z0-9_]{2,}|[\\p{IsHan}]{2,}").matcher(this.question);
        while (words.find() && terms.size() < 64) {
            String word = words.group();
            terms.add(word);
            if (Character.UnicodeScript.of(word.codePointAt(0)) == Character.UnicodeScript.HAN)
                for (int i = 0; i + 1 < word.length() && terms.size() < 64; i++) terms.add(word.substring(i, i + 2));
        }
    }

    static String resolve(String token, Set<String> allowed) {
        if (allowed.contains(token)) return token;
        return allowed.stream().filter(field -> ALIASES.getOrDefault(field, List.of()).contains(token))
                .findFirst().orElse(null);
    }

    private boolean mentions(String text) {
        return !text.isBlank() && question.contains(text.toLowerCase(Locale.ROOT));
    }

    private int fieldScore(String field) {
        return mentions(field) || ALIASES.getOrDefault(field, List.of()).stream().anyMatch(this::mentions) ? 3 : 0;
    }

    void field(MemoryScope scope, String key, String value) {
        var score = fieldScore(key) + (mentions(value) ? 1 : 0);
        candidates.add(new Entry(scope.name(), key, value, score, key, score > 0 ? "字段或值匹配" : "画像回退", true));
    }

    void previous(MemoryScope scope, String field, List<com.iceeboot.framework.model.agent.memory.MemoryData.PastFact> history) {
        if (history.isEmpty() || !(question.matches("(?s).*(以前|过去|之前|曾经|历史|previous|formerly|used to|before).*"))) return;
        for (int i = history.size() - 1; i >= 0; i--) {
            var fact = history.get(i);
            candidates.add(new Entry("history", scope + "." + field + "." + i,
                    Map.of("field", field, "previousValue", fact.value(), "replacedAt", fact.replacedAt()),
                    2 + fieldScore(field), field, "历史状态", false));
        }
    }

    void entity(String key, String name, String relation, String field, String value, Set<String> aliases) {
        int score = (mentions(name) ? 8 : 0) + (mentions(relation) ? 5 : 0);
        if (aliases.stream().anyMatch(this::mentions)) score += 8;
        candidates.add(new Entry("entities", key,
                Map.of("name", name, "relation", relation, "field", field, "value", value), score == 0 ? 0 : score + fieldScore(field), field, "实体名称、别名或关系匹配", false));
    }

    void article(String field, String title, String body) {
        int score = fieldScore(field) + (mentions(title) ? 5 : 0);
        String heading = title.toLowerCase(Locale.ROOT);
        String content = body.toLowerCase(Locale.ROOT);
        int matches = 0;
        for (String term : terms) {
            if (heading.contains(term)) matches += 2;
            else if (content.contains(term)) matches++;
        }
        score += Math.min(4, matches);
        candidates.add(new Entry("knowledge", field, Map.of("title", title, "body", body), score, field, "公共知识匹配", false));
    }

    Map<String, Map<String, Object>> select(AgentJsonCodec json, MemoryVectorSearch vectors, String owner) {
        candidates.sort(Comparator.comparingDouble(Entry::score).reversed());
        var scores = vectors.scores(owner, question, candidates.stream().map(e -> e.label() + " " + e.value()).toList());
        for (int i = 0; i < scores.length; i++) {
            if (scores[i] <= 0) continue;
            var e = candidates.get(i);
            candidates.set(i, new Entry(e.group(), e.key(), e.value(), e.score() + scores[i] * 4, e.label(),
                    e.score() > 0 ? e.reason() + "、向量匹配" : "向量匹配", false));
        }
        candidates.sort(Comparator.comparingDouble(Entry::score).reversed());
        var result = new LinkedHashMap<String, Map<String, Object>>();
        boolean matched = !candidates.isEmpty() && candidates.getFirst().score() > 0;
        int count = 0;
        for (Entry item : candidates) {
            if (count == 16 || (matched && item.score() == 0)) break;
            if (!matched && !item.fallback()) continue;
            var group = result.computeIfAbsent(item.group(), ignored -> new LinkedHashMap<>());
            group.put(item.key(), item.value());
            if (json.json(result).length() <= 6000) {
                count++;
                matches.add(item.group() + " · " + item.label() + " · " + item.reason());
            }
            else {
                group.remove(item.key());
                if (group.isEmpty()) result.remove(item.group());
            }
        }
        return result;
    }
}
