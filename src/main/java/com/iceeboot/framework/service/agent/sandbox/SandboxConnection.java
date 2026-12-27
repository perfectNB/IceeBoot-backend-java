package com.iceeboot.framework.service.agent.sandbox;

/** 仅运行时允许取得凭据，不进入发布快照、日志或前端响应。 */
public record SandboxConnection(String code, String engine, String endpoint, String domain, String apiKey) {
    @Override
    public String toString() {
        return "SandboxConnection[" + code + "]";
    }
}
