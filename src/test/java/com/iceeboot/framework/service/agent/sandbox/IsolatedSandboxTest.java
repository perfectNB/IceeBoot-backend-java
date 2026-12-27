package com.iceeboot.framework.service.agent.sandbox;

import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.config.agent.AgentProperties;
import com.iceeboot.framework.model.agent.SandboxConfig;
import com.iceeboot.framework.service.agent.runtime.RunRecorder;
import com.iceeboot.framework.service.agent.sandbox.storage.WorkspaceStore;
import com.iceeboot.framework.service.agent.sandbox.storage.WorkspaceSync;
import com.sun.net.httpserver.HttpServer;
import io.agentscope.harness.agent.sandbox.*;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class IsolatedSandboxTest {
    @SuppressWarnings("unchecked")
    private static Sandbox create(AgentSandboxProvider provider, SandboxConnection connection, String image) {
        var workspace = new WorkspaceSpec();
        workspace.setRoot("/home/user/workspace");
        workspace.setEnvironment(Map.of("DEMO", "fixture-value"));
        var template = new SandboxConfig(image, 60, 0, false, 0, connection.code());
        provider.validate(connection, template);
        var request = new AgentSandboxProvider.Request(connection, template, workspace, "user", "session", 1,
                "release", Map.of(), null, new ArrayList<>(), ignored -> {});
        var context = provider.filesystem(request).toSandboxContext();
        var client = (SandboxClient<SandboxClientOptions>) context.getClient();
        var sandbox = client.create(context.getWorkspaceSpec(), context.getSnapshotSpec(), context.getClientOptions());
        assertThat(client.serializeState(sandbox.getState())).doesNotContain("fixture-value", "test-key");
        return sandbox;
    }

    @Test
    void dockerRequiresOptInAndAnApprovedImage() throws Exception {
        var properties = new AgentProperties();
        var provider = new DockerSandboxProvider(properties);
        var connection = new SandboxConnection("docker", "DOCKER", "", "", "");
        var image = System.getenv().getOrDefault("ICEEBOOT_TEST_DOCKER_IMAGE", "test-python:latest");
        assertThatThrownBy(() -> create(provider, connection, image)).isInstanceOf(IceeBootException.class);
        properties.setDockerSandboxEnabled(true);
        assertThatThrownBy(() -> create(provider, connection, image)).isInstanceOf(IceeBootException.class);
        properties.getSandboxImages().add(image);
        try (var sandbox = create(provider, connection, image)) {
            assertThat(sandbox.isRunning()).isFalse();
            if (System.getenv("ICEEBOOT_TEST_DOCKER_IMAGE") != null) {
                provider.test(connection);
                sandbox.start();
                assertThat(sandbox.exec(null, "python3 -c 'print(6*7)'", 10).stdout().trim()).isEqualTo("42");
                var transfer = (SandboxFileTransfer) sandbox;
                transfer.uploadFile("test.txt", new byte[]{42});
                assertThat(transfer.downloadFile("test.txt")).containsExactly(42);
                verifyPersistentDirectory(properties, provider, connection, image, sandbox);
            }
        }
    }

    private void verifyPersistentDirectory(AgentProperties properties, DockerSandboxProvider provider,
            SandboxConnection connection, String image, Sandbox first) throws Exception {
        properties.getSandboxStorage().getConnections().add("docker");
        var objects = new HashMap<String, byte[]>();
        var sync = new WorkspaceSync(properties, Optional.of(new WorkspaceStore() {
            @Override public byte[] read(String key) { return objects.get(key); }
            @Override public void write(String key, byte[] data) { objects.put(key, data); }
        }));
        var recorder = mock(RunRecorder.class);
        var scope = new WorkspaceSync.Scope(connection.code(), 1, "release", "user", "session");
        sync.restore(scope, recorder, first);
        assertThat(first.exec(null, "echo demo > persistent/state.txt", 10).ok()).isTrue();
        var action = org.mockito.ArgumentCaptor.forClass(Runnable.class);
        verify(recorder).onWorkspaceSave(action.capture());
        action.getValue().run();
        assertThat(objects).hasSize(1);
        try (var next = create(provider, connection, image)) {
            next.start();
            sync.restore(scope, recorder, next);
            assertThat(next.exec(null, "cat persistent/state.txt", 10).stdout().trim()).isEqualTo("demo");
            assertThat(next.exec(null, "test ! -e test.txt", 10).ok()).isTrue();
        }
    }

    @Test
    void openSandboxCreatesExecutesAndDeletesOnceAndRejectsOtherOrigins() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String origin = "http://127.0.0.1:" + server.getAddress().getPort();
        var requests = new CopyOnWriteArrayList<String>();
        var proxy = new java.util.concurrent.atomic.AtomicReference<>(origin + "/proxy");
        server.createContext("/", exchange -> {
            try (exchange) {
                var path = exchange.getRequestURI().getPath();
                String key = exchange.getRequestHeaders().getFirst(OpenSandboxApi.AUTH);
                if (!"test-key".equals(key)) { exchange.sendResponseHeaders(401, -1); return; }
                requests.add(exchange.getRequestMethod() + " " + path);
                exchange.getRequestBody().readAllBytes();
                String body = switch (path) {
                    case "/v1/sandboxes" -> "{\"id\":\"abc\"}";
                    case "/v1/sandboxes/abc/endpoints/44772" -> "{\"endpoint\":\"" + proxy.get() + "\"}";
                    case "/proxy/command" -> "data: {\"type\":\"stdout\",\"text\":\"42\"}\n\ndata: {\"type\":\"execution_complete\"}\n\n";
                    case "/proxy/files/download" -> "file";
                    default -> "{}";
                };
                byte[] data = body.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, data.length);
                exchange.getResponseBody().write(data);
            }
        });
        server.start();
        try {
            var properties = new AgentProperties();
            properties.getSandboxImages().add("python:3");
            var provider = new OpenSandboxProvider(properties);
            var connection = new SandboxConnection("test", provider.engine(), origin, "", "test-key");
            provider.test(connection);
            try (var sandbox = create(provider, connection, "python:3")) {
                sandbox.start();
                assertThat(sandbox.exec(null, "echo 42", 15).stdout()).isEqualTo("42");
                var files = (SandboxFileTransfer) sandbox;
                assertThatThrownBy(() -> files.downloadFile("../forbidden")).isInstanceOf(IceeBootException.class);
                files.uploadFile("ok.txt", new byte[]{1});
                assertThat(files.downloadFile("ok.txt")).isEqualTo("file".getBytes(StandardCharsets.UTF_8));
                sandbox.shutdown();
            }
            assertThat(requests).containsOnlyOnce("POST /v1/sandboxes", "DELETE /v1/sandboxes/abc", "POST /proxy/files/upload");
            requests.clear();
            proxy.set("https://other.example.test/proxy");
            try (var sandbox = create(provider, connection, "python:3")) {
                assertThatThrownBy(sandbox::start).isInstanceOf(Exception.class);
            }
            assertThat(requests).containsOnlyOnce("DELETE /v1/sandboxes/abc").doesNotContain("GET /proxy/ping");
        } finally {
            server.stop(0);
        }
    }
}
