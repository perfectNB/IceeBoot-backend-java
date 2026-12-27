package com.iceeboot.framework.service.agent.runtime;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.config.agent.AgentProperties;
import okhttp3.*;
import org.apache.commons.codec.digest.DigestUtils;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

/** 只调用服务端配置的平台地址，管理操作不使用工作区访问令牌。
 * @author CodeIcee
 */
final class SandboxPlatform {
    private final AgentProperties.E2b platform;
    private final OkHttpClient client;
    private final String fingerprint;
    private final String code;

    String code() { return code; }

    /** 以当前平台和账户划分登记范围，禁止跨平台共享。 */
    SandboxPlatform(AgentProperties.E2b platform, OkHttpClient client) {
        this("aliyun-e2b", platform, client);
    }

    SandboxPlatform(String code, AgentProperties.E2b platform, OkHttpClient client) {
        this.code = code;
        this.platform = platform;
        this.client = client.newBuilder().callTimeout(5, TimeUnit.SECONDS)
                .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build();
        // 默认连接沿用历史指纹。即使两条连接共享凭据，也不能互相领取实例。
        String prefix = "aliyun-e2b".equals(code) ? "" : code + "\n";
        fingerprint = DigestUtils.sha256Hex(prefix + platform.getApiBaseUrl() + "\n" + platform.getDomain()
                + "\n" + platform.getApiKey());
    }

    /** 内部平台标识不作为外部接口字段。 */
    String fingerprint() {
        return fingerprint;
    }

    /** 沙箱标识只能作为单个路径段。 */
    private Request.Builder endpoint(String sandboxId, boolean renewal) {
        var url = HttpUrl.get(platform.getApiBaseUrl()).newBuilder().addPathSegment("sandboxes").addPathSegment(sandboxId);
        if (renewal) url.addPathSegment("timeout");
        return new Request.Builder().url(url.build()).header("X-API-Key", platform.getApiKey());
    }

    /** 和蜂巢一致，向 /timeout 发送从当前时刻起的新存活秒数。 */
    void renew(String sandboxId, int seconds) throws IOException {
        var body = RequestBody.create("{\"timeout\":" + seconds + "}", MediaType.get("application/json"));
        Request request = endpoint(sandboxId, true).post(body).build();
        try (Response response = client.newCall(request).execute()) {
            if (!response.isSuccessful()) throw new IceeBootException(ResponseMessage.Agent.SANDBOX_RENEW_FAILED);
        }
    }

    /** 实例已经自然消亡时，删除按成功处理。 */
    void destroy(String sandboxId) throws IOException {
        Request request = endpoint(sandboxId, false).delete().build();
        try (Response response = client.newCall(request).execute()) {
            if (!response.isSuccessful() && response.code() != 404) {
                throw new IceeBootException(ResponseMessage.Agent.SANDBOX_RELEASE_FAILED);
            }
        }
    }
}
