package com.iceeboot.framework.agent;

import com.iceeboot.framework.dto.update.agent.MemoryRequest;
import com.iceeboot.framework.enums.agent.AgentProgressType;
import com.iceeboot.framework.model.agent.Caller;
import com.iceeboot.framework.model.agent.InvokeRequest;
import com.iceeboot.framework.model.agent.memory.MemoryData.Extraction;
import com.iceeboot.framework.model.agent.memory.MemoryData.FieldType;
import com.iceeboot.framework.model.agent.memory.MemoryData.Suggestion;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

import static com.iceeboot.framework.enums.agent.MemoryScope.AGENT_USER;
import static org.assertj.core.api.Assertions.assertThat;

/** Opt-in benchmark using the actual harness and memory worker with a deterministic model and H2. */
class AgentLatencyIT {
    @Test void independentSessions() throws Exception {
        int concurrent = Integer.getInteger("bench.concurrency", 4);
        int requests = Integer.getInteger("bench.requests", 20);
        assertThat(concurrent).isBetween(1, 8);
        assertThat(requests).isGreaterThanOrEqualTo(concurrent);
        var app = new AgentMemoryIntegrationTest();
        app.setup();
        try (var pool = Executors.newFixedThreadPool(concurrent)) {
            app.settings.save(AGENT_USER, app.id, new MemoryRequest.PolicyDTO(0, true, false,
                    "记录城市", Map.of("city", FieldType.TEXT), false, true, Map.of()));
            var release = app.f.publish(app.agent);
            app.reply("收到");
            List<Callable<Long>> turns = new ArrayList<>();
            for (int i = 0; i < requests; i++) {
                String user = String.valueOf(100 + i);
                turns.add(() -> {
                    long start = System.nanoTime();
                    var first = new AtomicLong(-1);
                    var last = app.chat.stream("memory", new InvokeRequest("我住在杭州", "bench_" + user),
                                    new Caller(user, "test"))
                            .doOnNext(e -> {
                                if (e.type() == AgentProgressType.TEXT_DELTA && e.rootRunId().equals(e.runId())
                                        && !e.text().isEmpty())
                                    first.compareAndSet(-1, (System.nanoTime() - start) / 1_000_000);
                            }).blockLast(Duration.ofSeconds(30));
                    assertThat(last.type()).isEqualTo(AgentProgressType.RUN_FINISHED);
                    assertThat(first.get()).isNotNegative();
                    return first.get();
                });
            }
            var firstText = new ArrayList<Long>();
            for (var result : pool.invokeAll(turns)) firstText.add(result.get());
            app.reply(app.f.store.json(new Extraction(List.of(new Suggestion(AGENT_USER, "city", "杭州", "我住在杭州")))));
            for (int i = 0; i < requests; i++) app.worker.poll();
            for (int i = 0; i < requests; i++)
                assertThat(app.f.memoryTurns().read(release, String.valueOf(100 + i), "我的城市").context()).contains("杭州");
            var applied = app.f.jdbc.queryForList("""
                    SELECT DATEDIFF('MILLISECOND',j.create_time,c.update_time) FROM t_agent_memory_update_job j
                    JOIN t_agent_memory_change c ON c.job_id=j.id WHERE c.status='APPLIED'
                    """, Long.class);
            assertThat(applied).hasSize(requests);
            report("stream_first_text", concurrent, firstText);
            report("queue_to_applied", concurrent, applied);
        } finally {
            app.close();
        }
    }

    private void report(String metric, int concurrent, List<Long> samples) {
        var sorted = samples.stream().sorted().toList();
        System.out.printf("BENCH %s concurrency=%d samples=%d p50=%dms p95=%dms%n", metric, concurrent,
                sorted.size(), sorted.get((int) Math.ceil(sorted.size() * .50) - 1),
                sorted.get((int) Math.ceil(sorted.size() * .95) - 1));
    }
}
