package com.iceeboot.framework.service.agent.runtime;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import io.agentscope.core.message.ToolUseBlock;
import org.apache.commons.codec.digest.DigestUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** 只在短窗口内检查同一智能体相同调用的实际进展，支持交替重复的操作。
 * @author CodeIcee
 */
final class ToolRepetitionGuard {
    private static final ObjectMapper SORTED = new ObjectMapper().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
    private static final int WINDOW = 8;
    final Map<String, RunBudget.Repeat> history = new HashMap<>();
    final Set<String> warnings = new HashSet<>();

    /** 增量计算完整返回摘要，长结果即使只在预览区之外有变化也视为进展。
     * @author CodeIcee
     */
    record Attempt(String key, MessageDigest digest) {
        /** 按 SDK 发送顺序处理分片，不在内存或数据库额外保留返回正文。 */
        void update(String part) {
            digest.update(part.getBytes(StandardCharsets.UTF_8));
        }
    }

    /** 标准化参数顺序；在工具真正执行之前识别相同请求和同批重复。 */
    void prepare(String agent, List<ToolUseBlock> batch, int calls, Integer stop, Map<String, Attempt> pending) {
        history.values().removeIf(item -> calls - item.lastCall() >= WINDOW);
        var counts = new HashMap<String, Integer>();
        var attempts = new HashMap<String, Attempt>();
        for (var tool : batch) {
            if ("ask_human".equals(tool.getName())) continue;
            String key;
            try {
                key = DigestUtils.sha256Hex(SORTED.writeValueAsBytes(Arrays.asList(agent, tool.getName(), tool.getInput())));
            } catch (JsonProcessingException e) {
                throw new IceeBootException(ResponseMessage.Agent.CONFIG_SERIALIZATION_FAILED, e);
            }
            var previous = history.get(key);
            int count = counts.merge(key, 1, Integer::sum);
            if (previous != null) count += previous.count();
            if (stop != null && stop > 0 && count > 1 && count >= stop) {
                throw new IceeBootException(429, ResponseMessage.Agent.LIMIT_REPEAT);
            }
            attempts.put(tool.getId(), new Attempt(key, DigestUtils.getSha256Digest()));
        }
        pending.putAll(attempts);
    }

    /** 成功和失败的结果分开比较，结果变化时重新计数。 */
    boolean complete(String agent, Attempt attempt, String state, Integer warn, int calls) {
        attempt.update(state);
        var result = HexFormat.of().formatHex(attempt.digest().digest());
        var previous = history.get(attempt.key());
        int count = 1;
        if (previous != null && previous.resultHash().equals(result)) count += previous.count();
        history.put(attempt.key(), new RunBudget.Repeat(result, count, calls));
        if (warn == null || warn <= 0 || count < warn) return false;
        return warnings.add(agent);
    }
}
