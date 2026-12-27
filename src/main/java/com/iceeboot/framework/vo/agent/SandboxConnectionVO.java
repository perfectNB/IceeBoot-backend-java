package com.iceeboot.framework.vo.agent;

/** 不暴露密钥、密文或内部指纹。 */
public record SandboxConnectionVO(String code, String name, String engine, String endpoint, String domain,
                                  boolean enabled, boolean builtIn, long revision, boolean reusable, boolean persistent) {}
