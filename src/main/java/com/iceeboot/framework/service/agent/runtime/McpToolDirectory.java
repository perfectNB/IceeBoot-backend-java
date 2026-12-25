package com.iceeboot.framework.service.agent.runtime;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.model.agent.McpConfig;
import com.iceeboot.framework.service.agent.security.AgentSecrets;
import com.iceeboot.framework.service.agent.support.AgentProgressPreview;
import com.iceeboot.framework.vo.agent.AgentMcpToolVO;
import io.modelcontextprotocol.spec.McpSchema;
import org.apache.commons.codec.digest.DigestUtils;

import java.time.Duration;
import java.util.*;

/** 连接测试使用独立短连接，只读取目录，绝不复用登录用户的会话池。
 * @author CodeIcee
 */
public final class McpToolDirectory {
    private static final Duration TIMEOUT = Duration.ofSeconds(15);
    private static final ObjectMapper JSON = new ObjectMapper()
            .setSerializationInclusion(JsonInclude.Include.NON_NULL)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);

    /** 工具目录不持有会话和账号状态。 */
    private McpToolDirectory() {}

    /** 初始化并取得最新工具列表，任何第三方错误仅对外显示通用连接提示。 */
    private static List<McpSchema.Tool> read(McpConfig config, AgentSecrets secrets) {
        try (var client = McpSessionPool.connect("iceeboot_discovery", config, secrets)) {
            if (client == null) throw new IceeBootException(ResponseMessage.Agent.MCP_CONNECT_FAILED);
            var tools = client.initialize().then(reactor.core.publisher.Mono.defer(client::listTools)).block(TIMEOUT);
            if (tools == null) throw new IceeBootException(ResponseMessage.Agent.MCP_CONNECT_FAILED);
            return tools;
        } catch (RuntimeException failure) {
            throw new IceeBootException(ResponseMessage.Agent.MCP_CONNECT_FAILED);
        }
    }

    /** 仅返回公开工具定义。拒绝远端将认证请求头回显到目录。 */
    public static List<AgentMcpToolVO> discover(McpConfig config, AgentSecrets secrets) {
        var tools = read(config, secrets);
        var result = new ArrayList<AgentMcpToolVO>();
        var seen = new HashSet<String>();
        for (var tool : tools) {
            if (!seen.add(tool.name())) throw new IceeBootException(ResponseMessage.Agent.MCP_DIRECTORY_INVALID);
            result.add(describe(tool));
        }
        try {
            String response = JSON.writeValueAsString(result);
            if (response.length() > 1_000_000) throw new IceeBootException(ResponseMessage.Agent.MCP_DIRECTORY_INVALID);
            for (String stored : config.headers().values()) {
                String header = secrets.decrypt(stored);
                if (header != null && header.length() >= 6 && response.contains(header)) {
                    throw new IceeBootException(ResponseMessage.Agent.MCP_DIRECTORY_INVALID);
                }
            }
        } catch (com.fasterxml.jackson.core.JsonProcessingException error) {
            throw new IceeBootException(ResponseMessage.Agent.MCP_DIRECTORY_INVALID);
        }
        return result;
    }

    /** 用排序后的参数结构计算签名，键顺序变化不产生误报。 */
    static AgentMcpToolVO describe(McpSchema.Tool tool) {
        try {
            var name = tool.name();
            if (name == null || name.isBlank() || name.length() > 190 || name.equals("*") || tool.inputSchema() == null) {
                throw new IceeBootException(ResponseMessage.Agent.MCP_DIRECTORY_INVALID);
            }
            Map<String, Object> schema = JSON.convertValue(tool.inputSchema(), new TypeReference<>() {});
            var signature = DigestUtils.sha256Hex(JSON.writeValueAsBytes(List.of(name, schema)));
            return new AgentMcpToolVO(name, AgentProgressPreview.text(tool.description()), schema, signature);
        } catch (RuntimeException | com.fasterxml.jackson.core.JsonProcessingException error) {
            throw new IceeBootException(ResponseMessage.Agent.MCP_DIRECTORY_INVALID);
        }
    }

    /** 发布及预检使用新连接，旧版手填白名单不要求额外联网。 */
    public static void check(String code, McpConfig config, AgentSecrets secrets) {
        if (!config.toolSignatures().isEmpty()) verify(code, config, read(config, secrets));
    }

    /** 只校验授权目录，新增远端工具不会自动加入白名单。 */
    static void verify(String code, McpConfig config, List<McpSchema.Tool> tools) {
        if (config.toolSignatures().isEmpty()) return;
        var found = new HashSet<String>();
        for (var tool : tools) {
            if (!config.allowedTools().contains(tool.name())) continue;
            String expected = config.toolSignatures().get(tool.name());
            if (!found.add(tool.name()) || !describe(tool).signature().equals(expected)) {
                throw new IceeBootException(ResponseMessage.Agent.MCP_SIGNATURE_CHANGED.formatted(code));
            }
        }
        if (!found.containsAll(config.allowedTools())) {
            throw new IceeBootException(ResponseMessage.Agent.MCP_TOOL_NOT_FOUND.formatted(code));
        }
    }
}
