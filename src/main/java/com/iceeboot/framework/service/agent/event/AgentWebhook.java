package com.iceeboot.framework.service.agent.event;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.model.agent.AgentRunNotice;
import com.iceeboot.framework.service.agent.support.AgentJsonCodec;
import lombok.RequiredArgsConstructor;
import okhttp3.*;
import org.apache.commons.codec.digest.HmacAlgorithms;
import org.apache.commons.codec.digest.HmacUtils;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/** Webhook 只发送不含正文的通知，连接仅允许公网域名，不接受跳转、代理或客户端传来的凭据。
 * @author CodeIcee
 */
@Component
@RequiredArgsConstructor
public class AgentWebhook {
    private final AgentJsonCodec codec;
    private final OkHttpClient client = new OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
            .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
            .callTimeout(Duration.ofSeconds(6)).dns(AgentWebhook::resolve).build();

    /** 仅允许常规 HTTPS 域名和绝对路径，禁止 IP 字面量及 URL 内嵌凭据。 */
    public static void validate(String url) {
        try {
            URI uri = URI.create(url);
            String host = uri.getHost();
            if ("https".equals(uri.getScheme()) && host != null
                    && host.matches("(?i)[a-z0-9.-]+[.][a-z]{2,63}") && uri.getUserInfo() == null
                    && uri.getQuery() == null && uri.getFragment() == null
                    && (uri.getPort() == -1 || uri.getPort() == 443)) return;
        } catch (IllegalArgumentException invalid) {
            // 不向调用方暴露包含敏感信息的原始地址。
        }
        throw new IceeBootException(ResponseMessage.Agent.EVENT_WEBHOOK_INVALID);
    }

    /** 直接过滤 HTTP 客户端实际使用的 DNS 结果，避免检查后再次解析。 */
    private static List<InetAddress> resolve(String name) throws UnknownHostException {
        return Dns.SYSTEM.lookup(name).stream().filter(AgentWebhook::isPublic).toList();
    }

    /** 排除本地、私网、共享地址、保留地址和云平台元数据地址。 */
    static boolean isPublic(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) return false;
        byte[] bytes = address.getAddress();
        int first = Byte.toUnsignedInt(bytes[0]);
        int second = Byte.toUnsignedInt(bytes[1]);
        if (bytes.length == 16) {
            if (first < 32 || first > 63 || first == 32 && second == 2) return false;
            return first != 32 || second != 1 || Byte.toUnsignedInt(bytes[2]) > 1;
        }
        if (first == 100 && second >= 64 && second <= 127) return false;
        if (first == 192 && (second == 0 || second == 88)) return false;
        if (first == 198 && (second == 18 || second == 19 || second == 51)) return false;
        if (first == 203 && second == 0 && bytes[2] == 113) return false;
        return first > 0 && first < 224;
    }

    /** 验签使用原始 UTF-8 请求体，时间戳按秒计，同一投递编号跨重试保持不变。 */
    Request request(String url, String secret, AgentRunNotice notice, long seconds) {
        validate(url);
        String body = codec.json(notice);
        var hmac = new HmacUtils(HmacAlgorithms.HMAC_SHA_256, secret.getBytes(StandardCharsets.UTF_8));
        String signature = hmac.hmacHex((seconds + "." + notice.deliveryId() + "." + body).getBytes(StandardCharsets.UTF_8));
        return new Request.Builder().url(url)
                .header("X-IceeBoot-Delivery", notice.deliveryId())
                .header("X-IceeBoot-Timestamp", String.valueOf(seconds))
                .header("X-IceeBoot-Signature", "sha256=" + signature)
                .post(RequestBody.create(body, MediaType.get("application/json; charset=utf-8"))).build();
    }

    /** 不读取或记录回调响应正文，所有重试由数据库任务调度。 */
    public int send(String url, String secret, AgentRunNotice notice) throws IOException {
        var request = request(url, secret, notice, Instant.now().getEpochSecond());
        try (Response response = client.newCall(request).execute()) {
            return response.code();
        }
    }
}
