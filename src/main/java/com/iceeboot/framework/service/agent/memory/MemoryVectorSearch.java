package com.iceeboot.framework.service.agent.memory;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.codec.digest.DigestUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;

@Component
public final class MemoryVectorSearch {
    private static final int MAX_CANDIDATES = 96;
    private static final int MAX_CACHED_VECTORS = 1024;
    private static final long CACHE_TTL = Duration.ofMinutes(10).toMillis();
    private record Cached(double[] vector, long at) {}

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofMillis(800)).build();
    private final Map<String,Cached> cache = new LinkedHashMap<>(128, .75f, true);
    private final ObjectMapper json;
    private final String endpoint, model, token;
    private final double threshold;

    public MemoryVectorSearch(ObjectMapper json,
            @Value("${iceeboot.memory.embedding.endpoint:}") String endpoint,
            @Value("${iceeboot.memory.embedding.model:}") String model,
            @Value("${iceeboot.memory.embedding.api-key:}") String token,
            @Value("${iceeboot.memory.embedding.min-similarity:0.65}") double threshold) {
        this.json = json;
        this.endpoint = endpoint;
        this.model = model;
        this.token = token;
        this.threshold = threshold;
    }

    /** 调用方已经按用户、字段授权、归档状态筛选；缓存只保留散列键和向量。 */
    public double[] scores(String owner, String question, List<String> candidates) {
        double[] scores = new double[candidates.size()];
        if (endpoint.isBlank() || model.isBlank() || candidates.isEmpty()) return scores;
        int count = Math.min(MAX_CANDIDATES, candidates.size());
        try {
            var inputs = new ArrayList<String>();
            inputs.add(question.substring(0, Math.min(2000, question.length())));
            var keys = new ArrayList<String>();
            var missing = new ArrayList<Integer>();
            double[][] vectors = new double[count][];
            for (int i = 0; i < count; i++) {
                String text = candidates.get(i);
                String key = DigestUtils.sha256Hex(owner + "\0" + text);
                keys.add(key);
                vectors[i] = get(key);
                if (vectors[i] == null) {
                    missing.add(i);
                    inputs.add(text.substring(0, Math.min(4000, text.length())));
                }
            }
            double[][] batch = embed(inputs);
            if (batch.length == 0) return scores;
            for (int i = 0; i < missing.size(); i++) {
                int index = missing.get(i);
                vectors[index] = batch[i + 1];
                put(keys.get(index), vectors[index]);
            }
            for (int i = 0; i < count; i++) {
                double cosine = similarity(batch[0], vectors[i]);
                if (cosine > 0 && cosine >= threshold) scores[i] = cosine;
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (IOException | IllegalArgumentException unavailable) {
            // 超时或供应商格式异常时回退本地检索。不记录原文和凭据。
        }
        return scores;
    }

    private double[][] embed(List<String> inputs) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create(endpoint)).timeout(Duration.ofMillis(1800))
                .header("Content-Type", "application/json");
        if (!token.isBlank()) request.header("Authorization", "Bearer " + token);
        var body = json.writeValueAsBytes(Map.of("model", model, "input", inputs));
        var response = client.send(request.POST(HttpRequest.BodyPublishers.ofByteArray(body)).build(), HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() != 200) return new double[0][];
        var entries = json.readTree(response.body());
        if (entries == null || !entries.path("data").isArray() || entries.path("data").size() != inputs.size()) return new double[0][];
        double[][] batch = new double[inputs.size()][];
        int dimension = 0;
        for (var entry : entries.path("data")) {
            int index = entry.path("index").asInt(-1);
            var embedding = entry.path("embedding");
            if (index < 0 || index >= batch.length || batch[index] != null || !embedding.isArray()
                    || embedding.size() == 0 || embedding.size() > 4096 || (dimension != 0 && embedding.size() != dimension)) return new double[0][];
            dimension = embedding.size();
            batch[index] = json.treeToValue(embedding, double[].class);
        }
        return batch;
    }

    private synchronized double[] get(String key) {
        var cached = cache.get(key);
        if (cached != null && System.currentTimeMillis() - cached.at() < CACHE_TTL) return cached.vector();
        return null;
    }

    private synchronized void put(String key, double[] vector) {
        cache.put(key, new Cached(vector, System.currentTimeMillis()));
        if (cache.size() > MAX_CACHED_VECTORS) cache.remove(cache.keySet().iterator().next());
    }

    private static double similarity(double[] a, double[] b) {
        if (a.length != b.length) return 0;
        double product = 0, normA = 0, normB = 0;
        for (int i = 0; i < a.length; i++) {
            product += a[i] * b[i];
            normA += a[i] * a[i];
            normB += b[i] * b[i];
        }
        return product / Math.sqrt(normA * normB);
    }
}
