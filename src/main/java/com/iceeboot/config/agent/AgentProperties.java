package com.iceeboot.config.agent;

import lombok.Data;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@org.springframework.validation.annotation.Validated
@ConfigurationProperties(prefix = "iceeboot.agent")
public class AgentProperties {
    /** 业务端按智能体编码显式授权，未配置时仅超级管理员可调用。 */
    private java.util.Map<String, String> invocationPermissions = new java.util.LinkedHashMap<>();

    @lombok.ToString.Exclude private String encryptionKey = "";

    /** 当前写入使用的密钥标识；更换密钥时必须同时更换标识。 */
    private String encryptionKeyId = "primary";

    /** 只用于读取历史密文，键名为旧 keyId；legacy 对应 enc:v1。 */
    @lombok.ToString.Exclude
    private java.util.Map<String, String> decryptionKeys = new java.util.LinkedHashMap<>();

    @jakarta.validation.constraints.Min(0)
    private int dailyModelRequestLimit = 1000;

    @jakarta.validation.constraints.Min(1)
    private int maxModelRequestsPerRun = 100;

    /** 按模型连接 ID 配置，每百万 Token 的人民币价格。缺省时费用保持未知。 */
    @jakarta.validation.Valid
    private java.util.Map<Long, TokenPrice> tokenPrices = new java.util.LinkedHashMap<>();

    @Data
    public static class TokenPrice {
        @jakarta.validation.constraints.NotBlank private String model;
        @jakarta.validation.constraints.NotNull @jakarta.validation.constraints.PositiveOrZero
        private java.math.BigDecimal input;
        @jakarta.validation.constraints.NotNull @jakarta.validation.constraints.PositiveOrZero
        private java.math.BigDecimal output;
        @jakarta.validation.constraints.PositiveOrZero private java.math.BigDecimal cacheRead;
        @jakarta.validation.constraints.PositiveOrZero private java.math.BigDecimal cacheWrite;

        public java.math.BigDecimal estimate(long in, long out, Long read, Long written) {
            var readRate = cacheRead == null ? input : cacheRead;
            var writeRate = cacheWrite == null ? input : cacheWrite;
            if (read == null && readRate.compareTo(input) != 0) return null;
            if (written == null && writeRate.compareTo(input) != 0) return null;
            long hits = read == null ? 0 : read;
            long writes = written == null ? 0 : written;
            if (hits + writes > in) return null;
            return input.multiply(java.math.BigDecimal.valueOf(in - hits - writes))
                    .add(output.multiply(java.math.BigDecimal.valueOf(out)))
                    .add(readRate.multiply(java.math.BigDecimal.valueOf(hits)))
                    .add(writeRate.multiply(java.math.BigDecimal.valueOf(writes))).movePointLeft(6);
        }
    }

    private String workspace = "./.agentscope/iceeboot";
    private String projectApiBaseUrl = "http://127.0.0.1:8848/iceeboot/api";

    @jakarta.validation.constraints.Min(1)
    private int executionTimeoutSeconds = 300;
    /** 人工答复的独立有效期，挂起期间不消耗执行时限。 */
    @jakarta.validation.constraints.Min(1)
    @jakarta.validation.constraints.Max(604800)
    private int interactionTimeoutSeconds = 86400;

    @jakarta.validation.constraints.Min(1)
    private int maxConcurrentRuns = 8;

    /** 每个用户和智能体在单节点的并发上限，默认各为八个。 */
    @jakarta.validation.constraints.Min(1)
    private int maxConcurrentRunsPerUser = 8;
    @jakarta.validation.constraints.Min(1)
    private int maxConcurrentRunsPerAgent = 8;
    @jakarta.validation.constraints.Min(1)
    private int maxConcurrentRequestsPerModel = 8;

    /** 队列长度和排队时间独立于执行超时。 */
    @jakarta.validation.constraints.Min(1)
    private int maxQueuedJobs = 500;
    @jakarta.validation.constraints.Min(1)
    private int queueTimeoutSeconds = 900;


    /** 定时任务独立线程数，仍受总运行并发限制。 */
    @jakarta.validation.constraints.Min(1)
    @jakarta.validation.constraints.Max(32)
    private int scheduleConcurrency = 2;

    @jakarta.validation.Valid
    private MemoryWorker memoryWorker = new MemoryWorker();

    @Data
    public static class MemoryWorker {
        @jakarta.validation.constraints.Min(1) @jakarta.validation.constraints.Max(16)
        private int concurrency = 2;
        @jakarta.validation.constraints.Min(1) @jakarta.validation.constraints.Max(16)
        private int batchSize = 2;
        @jakarta.validation.constraints.Min(1) @jakarta.validation.constraints.Max(300)
        private int intervalSeconds = 3;
        @jakarta.validation.constraints.Min(1) @jakarta.validation.constraints.Max(600)
        private int timeoutSeconds = 120;
        @jakarta.validation.constraints.Min(1) @jakarta.validation.constraints.Max(10)
        private int maxAttempts = 3;
    }

    @jakarta.validation.constraints.Min(1) @jakarta.validation.constraints.Max(8)
    private int knowledgeConcurrency = 2;
    @jakarta.validation.constraints.Min(1) @jakarta.validation.constraints.Max(120)
    private int knowledgeTimeoutSeconds = 10;

    @jakarta.validation.Valid
    private Context context = new Context();

    @Data
    public static class Context {
        /** 超过阈值时由 SDK 将较早对话摘要化，数据库展示记录不受影响。 */
        @jakarta.validation.constraints.Min(4096)
        private int compactTriggerTokens = Integer.MAX_VALUE;
        @jakarta.validation.constraints.Min(1024)
        private int keepRecentTokens = 8000;
        @jakarta.validation.constraints.Min(1024)
        private int maxToolResultCharacters = 12000;
        @jakarta.validation.constraints.Min(256)
        private int toolPreviewCharacters = 2000;
        @jakarta.validation.constraints.AssertTrue(message = "上下文保留预算和工具预览必须小于各自的触发上限")
        public boolean isBudgetValid() {
            return keepRecentTokens < compactTriggerTokens && toolPreviewCharacters < maxToolResultCharacters;
        }
    }

    private E2b e2b = new E2b();
    private E2b compatibleE2b = new E2b();
    /** 仅允许运维明确授权的目标接收沙箱凭据和用户文件。 */
    private java.util.Set<String> sandboxEndpoints = new java.util.HashSet<>();
    private java.util.Set<String> sandboxDomains = new java.util.HashSet<>();
    private java.util.Set<String> sandboxImages = new java.util.HashSet<>();
    private boolean dockerSandboxEnabled;

    private SandboxStorage sandboxStorage = new SandboxStorage();

    @Data
    public static class SandboxStorage {
        private String provider = "none";
        private java.util.Set<String> connections = new java.util.HashSet<>();
        private String endpoint;
        private String bucket;
        @lombok.ToString.Exclude private String accessKeyId;
        @lombok.ToString.Exclude private String accessKeySecret;
    }


    @Data
    public static class E2b {
        @lombok.ToString.Exclude private String apiKey = "";
        private String apiBaseUrl = "";
        private String domain = "";
    }
}
