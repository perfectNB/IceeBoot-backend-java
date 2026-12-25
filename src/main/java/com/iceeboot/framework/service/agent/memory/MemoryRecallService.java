package com.iceeboot.framework.service.agent.memory;

import com.iceeboot.framework.enums.agent.MemoryScope;
import com.iceeboot.framework.mapper.agent.AgentMemoryMapper;
import com.iceeboot.framework.model.agent.PublishedAgent;
import com.iceeboot.framework.service.agent.security.AgentSecrets;
import com.iceeboot.framework.service.agent.support.AgentJsonCodec;
import com.iceeboot.framework.vo.agent.AgentRecallVO.Item;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.*;

/** 检索完整授权画像及近期采纳的专属事实，不受模型首轮注入长度限制。
 * @author CodeIcee
 */
@Service
@RequiredArgsConstructor
public class MemoryRecallService {
    private final MemoryProfileService profiles;
    private final MemorySettingsService settings;
    private final AgentMemoryMapper memoryMapper;
    private final AgentSecrets secrets;
    private final AgentJsonCodec json;

    /** 关联发布版本的策略与当前共享授权，停用后立即关闭读取。 */
    private Set<String> readable(PublishedAgent release, String userId, MemoryScope scope) {
        long agentId = release.agent().id();
        var active = settings.rule(scope, agentId);
        if (!active.enabled()) return Set.of();
        var fields = new LinkedHashSet<>(active.fields().keySet());
        if (scope == MemoryScope.USER) {
            fields.retainAll(settings.grant(userId, agentId).readFields());
            return fields;
        }
        for (var rule : release.memoryRules()) {
            if (rule.scope() != scope || !rule.enabled()) continue;
            fields.retainAll(rule.fields().keySet());
            return fields;
        }
        return Set.of();
    }

    /** 仅向拥有读取范围的会话开放工具。 */
    public boolean available(PublishedAgent release, String userId) {
        for (MemoryScope scope : MemoryScope.values()) {
            if (!readable(release, userId, scope).isEmpty()) return true;
        }
        return false;
    }

    /** 重新核对字段，历史值与当前值分开标注，公共经验和通用画像只使用已生效的当前值。 */
    public List<Item> search(PublishedAgent release, String userId, List<String> terms) {
        var current = new ArrayList<Item>();
        var history = new LinkedHashSet<Item>();
        for (var scope : MemoryScope.values()) {
            var fields = readable(release, userId, scope);
            if (fields.isEmpty()) continue;
            var row = profiles.find(scope, release.agent().id(), userId);
            if (row == null || !"ACTIVE".equals(row.getStatus())) continue;
            var document = profiles.document(row);
            fields.removeAll(document.forgotten());
            fields.retainAll(document.values().keySet());
            String source = switch (scope) {
                case AGENT_USER -> "专属画像";
                case USER -> "通用画像";
                case AGENT -> "公共经验";
            };
            for (String field : fields) {
                String value = document.values().get(field);
                if (matches(field, value, terms)) {
                    current.add(new Item(source, field, value, null, null, false));
                }
            }
            if (scope != MemoryScope.AGENT_USER || fields.isEmpty()) continue;
            for (var change : memoryMapper.recentAccepted(row.getId(), row.getForgetEpoch())) {
                var past = json.map(secrets.decrypt(change.getPatchCiphertext()), String.class);
                for (var entry : past.entrySet()) {
                    String field = entry.getKey();
                    String value = entry.getValue();
                    if (!fields.contains(field) || value.equals(document.values().get(field))) continue;
                    if (matches(field, value, terms)) {
                        history.add(new Item("专属画像历史值（非当前）", field, value, null, null, false));
                    }
                }
            }
        }
        current.addAll(history);
        return current;
    }

    /** 每个关键词必须出现在可读的字段名或值中，禁止用隐藏证据判断命中。 */
    private boolean matches(String field, String value, List<String> terms) {
        String text = (field + " " + value).toLowerCase(Locale.ROOT);
        for (String term : terms) {
            if (!text.contains(term)) return false;
        }
        return true;
    }
}
