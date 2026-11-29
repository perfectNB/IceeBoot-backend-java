package com.iceeboot.framework.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.iceeboot.framework.service.agent.memory.MemoryVectorSearch;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import java.net.InetSocketAddress;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import static org.assertj.core.api.Assertions.assertThat;

class MemoryVectorSearchTest {
    @Test void semanticScoresUseProviderIndicesAndCacheOnlyWithinTheSameOwner() throws Exception {
        var json = new ObjectMapper();
        var requests = new CopyOnWriteArrayList<List<String>>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/embeddings", exchange -> {
            var texts = json.readTree(exchange.getRequestBody()).required("input");
            var input = new ArrayList<String>();
            var data = new ArrayList<Map<String,Object>>();
            for (int i = 0; i < texts.size(); i++) {
                String text = texts.get(i).asText();
                input.add(text);
                List<Double> embedding = text.contains("北京") ? List.of(0d,1d) : List.of(1d,0d);
                data.addFirst(Map.of("index",i,"embedding",embedding));
            }
            requests.add(input);
            byte[] response = json.writeValueAsBytes(Map.of("data",data));
            exchange.sendResponseHeaders(200, response.length);
            try (var out = exchange.getResponseBody()) { out.write(response); }
        });
        server.start();
        var vectors = new MemoryVectorSearch(json, "http://127.0.0.1:" + server.getAddress().getPort() + "/embeddings", "fixture", "", .7);
        try {
            var facts = List.of("Java","北京");
            assertThat(vectors.scores("17/7", "首选编程工具", facts)).containsExactly(1d,0d);
            vectors.scores("17/7", "开发时偏好什么", facts);
            vectors.scores("17/8", "开发时偏好什么", facts);
            assertThat(requests.get(1)).containsExactly("开发时偏好什么");
            assertThat(requests.get(2)).containsExactly("开发时偏好什么","Java","北京");
        } finally { server.stop(0); }
        assertThat(vectors.scores("17/8", "开发时偏好什么", List.of("Java"))).containsExactly(0d);
    }
}
