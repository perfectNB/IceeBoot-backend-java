package com.iceeboot.framework.service.agent.event;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.model.agent.AgentRunNotice;
import com.iceeboot.framework.service.agent.support.AgentJsonCodec;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 验证跨语言验签契约与公网地址规则，无真实网络请求。
 * @author CodeIcee
 */
class AgentWebhookTest {
    /** 接收端根据收到的原始字节和请求头独立计算签名。 */
    @Test
    void signsRawBodyAndIdentity() throws Exception {
        String secret = "test-hook-".repeat(4);
        var webhook = new AgentWebhook(new AgentJsonCodec(new ObjectMapper()));
        var notice = new AgentRunNotice("32", "order.paid", "r", "FINISHED", "r", "SUCCEEDED");
        var request = webhook.request("https://example.org/events", secret, notice, 1000);
        var body = new okio.Buffer();
        request.body().writeTo(body);
        var hmac = Mac.getInstance("HmacSHA256");
        hmac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        hmac.update("1000.32.".getBytes(StandardCharsets.UTF_8));
        assertThat(request.header("X-IceeBoot-Signature")).isEqualTo("sha256=" + HexFormat.of().formatHex(hmac.doFinal(body.readByteArray())));
        assertThat(request.header("X-IceeBoot-Delivery")).isEqualTo("32");
        assertThat(request.header("X-IceeBoot-Timestamp")).isEqualTo("1000");
        assertThat(request.header("Authorization")).isNull();
    }

    /** 真实 Spring 发布器分发输入和本地通知，HTTP 失败不携带对方返回正文。 */
    @Test
    void localAndRemoteAreIndependent() throws Exception {
        var service = mock(com.iceeboot.framework.service.agent.IAgentBusinessEventService.class);
        var outbox = mock(AgentEventOutbox.class);
        var secrets = mock(com.iceeboot.framework.service.agent.security.AgentSecrets.class);
        var webhook = mock(AgentWebhook.class);
        var input = new com.iceeboot.framework.model.agent.AgentBusinessEvent("order.paid", "42", "请处理", null);
        var notice = new AgentRunNotice("42", "order.paid", "r", "FINISHED", "r", "SUCCEEDED");
        var local = new AgentEventOutbox.Delivery(42, 1, 0, true, "SPRING", "", "", notice);
        var http = new AgentEventOutbox.Delivery(43, 1, 0, true, "WEBHOOK", "https://example.org", "cipher", notice);
        when(outbox.claim(eq(42L), anyLong())).thenReturn(local);
        when(outbox.claim(eq(43L), anyLong())).thenReturn(http);
        when(secrets.decrypt("cipher")).thenReturn("secret");
        when(webhook.send(http.url(), "secret", notice)).thenThrow(new java.io.IOException("sensitive"));
        try (var context = new org.springframework.context.annotation.AnnotationConfigApplicationContext()) {
            var dispatcher = new AgentEventDispatcher(service, outbox, context, secrets, webhook);
            var received = new java.util.ArrayList<AgentRunNotice>();
            context.registerBean(AgentEventDispatcher.class, () -> dispatcher);
            context.addApplicationListener(event -> {
                if (event instanceof org.springframework.context.PayloadApplicationEvent<?> payload
                        && payload.getPayload() instanceof AgentRunNotice value) received.add(value);
            });
            context.refresh();
            context.publishEvent(input);
            verify(service).trigger(input);
            dispatcher.deliver(42);
            dispatcher.deliver(43);
            assertThat(received).containsExactly(notice);
            verify(outbox).finish(eq(http), eq(false), eq("通知发送失败"), anyLong());
            verify(outbox).finish(eq(local), eq(true), eq("已发布本地事件"), anyLong());
        }
    }

    /** 禁止非加密连接、地址内凭据、IP 字面量、私有与元数据地址。 */
    @Test
    void preventsPrivateDestinations() throws Exception {
        for (String url : List.of("http://example.org", "https://example.org?token=value", "https://name@example.org",
                "https://127.0.0.1", "https://[::1]", "https://localhost", "https://example.org:8080/")) {
            assertThatThrownBy(() -> AgentWebhook.validate(url)).isInstanceOf(IceeBootException.class);
        }
        for (String ip : List.of("169.254.169.254", "100.100.100.200", "10.0.0.1", "172.16.1.1",
                "127.0.0.1", "192.168.0.1", "::1", "fe80::1", "fc00::2")) {
            assertThat(AgentWebhook.isPublic(InetAddress.getByName(ip))).isFalse();
        }
    }
}
