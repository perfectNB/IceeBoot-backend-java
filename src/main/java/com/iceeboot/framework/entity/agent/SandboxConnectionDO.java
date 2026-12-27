package com.iceeboot.framework.entity.agent;

/** 连接编码及目标在创建后固定，凭据只保存密文。 */
public record SandboxConnectionDO(String code, String name, String engine, String endpoint, String domain,
                                  String credential, boolean enabled, long revision) {
    @Override
    public String toString() {
        return "SandboxConnectionDO[" + code + "]";
    }
}
