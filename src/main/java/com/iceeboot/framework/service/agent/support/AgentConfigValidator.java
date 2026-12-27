package com.iceeboot.framework.service.agent.support;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.model.agent.Generation;

import java.net.URI;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.Set;

public final class AgentConfigValidator {
    private AgentConfigValidator() {}

    public static void validateGeneration(Generation g) {
        if (g == null) return;
        if (g.extra() != null) {
            Set<String> reserved =
                    Set.of(
                            "model",
                            "messages",
                            "tools",
                            "tool_choice",
                            "stream",
                            "api_key",
                            "base_url",
                            "response_format");
            require(
                    Collections.disjoint(g.extra().keySet(), reserved),
                    ResponseMessage.Agent.GENERATION_RESERVED_PARAMETER);
        }
    }

    public static void validateEndpoint(String value) {
        try {
            URI u = URI.create(value);
            require(
                    Set.of("https", "http").contains(u.getScheme())
                            && u.getHost() != null
                            && u.getUserInfo() == null
                            && u.getFragment() == null,
                    ResponseMessage.Agent.ENDPOINT_INVALID);
        } catch (IceeBootException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new IceeBootException(ResponseMessage.Agent.ENDPOINT_INVALID, e);
        }
    }

    public static void validateResourcePath(String path) {
        require(
                path != null
                        && !path.isBlank()
                        && !path.contains("\\")
                        && !path.contains("\u0000")
                        && !Path.of(path).isAbsolute()
                        && !Arrays.asList(path.split("/")).contains("..")
                        && !path.equals("SKILL.md"),
                ResponseMessage.Agent.SKILL_RESOURCE_PATH_INVALID);
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new IceeBootException(message);
    }
}
