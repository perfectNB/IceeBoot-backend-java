package com.iceeboot.framework.service.agent.sandbox;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.service.agent.IAgentFileService;
import io.agentscope.harness.agent.sandbox.ExecResult;
import okhttp3.*;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** 每个实例独立持有控制面和 execd 的访问上下文。仅允许同源代理，不跟随重定向。 */
final class OpenSandboxApi {
    static final String AUTH = "OPEN-SANDBOX-API-KEY";
    private static final String EXEC_TOKEN = "X-EXECD-ACCESS-TOKEN";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final MediaType JSON_TYPE = MediaType.get("application/json");
    private static final int MAX_OUTPUT = 1024 * 1024;
    private final SandboxConnection connection;
    private final String base;
    private String instance;
    private HttpUrl proxy;
    private String token;

    OpenSandboxApi(SandboxConnection connection) {
        this.connection = connection;
        base = connection.endpoint() + "/v1/sandboxes";
    }

    private Request.Builder management(String url) {
        return new Request.Builder().url(url).header(AUTH, connection.apiKey());
    }

    private Request.Builder execd(String path) {
        var builder = management(proxy + path);
        if (token != null) builder.header(EXEC_TOKEN, token);
        return builder;
    }

    private static IceeBootException unavailable() {
        return new IceeBootException(ResponseMessage.Agent.SANDBOX_CONNECTION_FAILED);
    }

    private static RequestBody json(Object value) throws IOException {
        return RequestBody.create(JSON.writeValueAsBytes(value), JSON_TYPE);
    }

    private static byte[] call(Request request, int limit) throws IOException {
        try (Response response = SandboxHttp.CLIENT.newCall(request).execute()) {
            if (!response.isSuccessful() || response.body() == null) throw unavailable();
            byte[] bytes = response.body().byteStream().readNBytes(limit + 1);
            if (bytes.length > limit) throw new IceeBootException(ResponseMessage.Agent.FILE_INVALID);
            return bytes;
        }
    }

    void create(String image, int timeout, Map<String, String> environment) throws Exception {
        var payload = Map.of("image", Map.of("uri", image), "timeout", timeout, "env", environment,
                "resourceLimits", Map.of("cpu", "1", "memory", "512Mi"),
                "entrypoint", new String[]{"tail", "-f", "/dev/null"});
        var response = call(management(base).post(json(payload)).build(), MAX_OUTPUT);
        String id = JSON.readTree(response).path("id").asText("");
        if (!id.matches("[a-zA-Z0-9_-]{1,128}")) throw unavailable();
        instance = base + "/" + id;
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        do {
            try {
                var request = management(instance + "/endpoints/44772?use_server_proxy=true").get().build();
                try (var endpoint = SandboxHttp.CLIENT.newCall(request).execute()) {
                    if (endpoint.isSuccessful() && endpoint.body() != null) {
                        configureProxy(JSON.readTree(endpoint.body().byteStream().readNBytes(65536)));
                    } else if (endpoint.code() == 401 || endpoint.code() == 403) throw unavailable();
                }
                if (proxy != null) {
                    try (var ping = SandboxHttp.CLIENT.newCall(execd("/ping").get().build()).execute()) {
                        if (ping.isSuccessful()) return;
                    }
                }
            } catch (IOException pending) {
                // 创建是异步的，代理和 execd 可能尚未就绪。只重试读取操作。
            }
            Thread.sleep(400);
        } while (System.nanoTime() < deadline);
        throw unavailable();
    }

    private void configureProxy(JsonNode result) {
        String address = result.path("endpoint").asText("");
        var origin = HttpUrl.get(connection.endpoint());
        var target = HttpUrl.parse(address.contains("://") ? address : origin.scheme() + "://" + address);
        if (target == null || !origin.scheme().equals(target.scheme()) || !origin.host().equals(target.host())
                || origin.port() != target.port() || !target.username().isEmpty() || !target.password().isEmpty()
                || target.query() != null || target.fragment() != null || target.encodedPath().equals("/"))
            throw new IceeBootException(ResponseMessage.Agent.SANDBOX_TARGET_INVALID);
        proxy = HttpUrl.get(target.toString().replaceFirst("/+$", ""));
        result.path("headers").fields().forEachRemaining(entry -> {
            if (EXEC_TOKEN.equalsIgnoreCase(entry.getKey())) token = entry.getValue().asText();
        });
    }

    void destroy() throws IOException {
        if (instance == null) return;
        try (Response response = SandboxHttp.CLIENT.newCall(management(instance).delete().build()).execute()) {
            if (!response.isSuccessful() && response.code() != 404)
                throw new IceeBootException(ResponseMessage.Agent.SANDBOX_RELEASE_FAILED);
            instance = null;
        }
    }

    void upload(String path, byte[] data) throws IOException {
        var body = new MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("metadata", null, json(Map.of("path", path, "mode", 600)))
                .addFormDataPart("file", "content", RequestBody.create(data, MediaType.get("application/octet-stream")))
                .build();
        call(execd("/files/upload").post(body).build(), MAX_OUTPUT);
    }

    byte[] download(String path) throws IOException {
        var url = proxy.newBuilder().addPathSegments("files/download").addQueryParameter("path", path).build();
        return call(execd("/files/download").url(url).get().build(), (int) IAgentFileService.MAX_BYTES);
    }

    ExecResult execute(String cwd, String command, int seconds) throws IOException {
        int timeout = Math.clamp(seconds, 1, 3600);
        var payload = Map.of("command", command, "cwd", cwd, "background", false, "timeout", timeout * 1000);
        var request = execd("/command").post(json(payload)).build();
        var client = SandboxHttp.CLIENT.newBuilder().readTimeout(timeout + 5, TimeUnit.SECONDS)
                .callTimeout(timeout + 5, TimeUnit.SECONDS).build();
        try (var response = client.newCall(request).execute()) {
            if (!response.isSuccessful() || response.body() == null) throw unavailable();
            var source = response.body().source();
            var stdout = new StringBuilder();
            var stderr = new StringBuilder();
            boolean truncated = false;
            while (!source.exhausted()) {
                String line = source.readUtf8LineStrict(4L * MAX_OUTPUT);
                if (line.startsWith("data:")) line = line.substring(5).stripLeading();
                if (!line.startsWith("{")) continue;
                var event = JSON.readTree(line);
                String type = event.path("type").asText();
                if ("execution_complete".equals(type))
                    return new ExecResult(event.path("exit_code").asInt(0), stdout.toString(), stderr.toString(), truncated);
                if ("error".equals(type)) {
                    int code = event.path("error").path("exit_code").asInt(1);
                    return new ExecResult(code == 0 ? 1 : code, stdout.toString(), stderr.toString(), truncated);
                }
                if (!"stdout".equals(type) && !"stderr".equals(type)) continue;
                String text = event.path("text").asText();
                int remaining = MAX_OUTPUT - stdout.length() - stderr.length();
                truncated |= text.length() > remaining;
                ("stdout".equals(type) ? stdout : stderr).append(text, 0, Math.min(remaining, text.length()));
            }
            throw unavailable();
        }
    }
}
