package com.natsu.lightbox.common.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class LightboxMetrics {

    private final MeterRegistry registry;

    public LightboxMetrics(@Autowired(required = false) MeterRegistry meterRegistry) {
        this.registry = meterRegistry != null ? meterRegistry : new SimpleMeterRegistry();
    }

    public MeterRegistry getRegistry() {
        return registry;
    }

    public void recordAsyncTaskEnqueued(String taskType) {
        Counter.builder("lightbox.async.task.enqueued")
                .tag("type", taskType != null ? taskType : "UNKNOWN")
                .description("Count of async tasks enqueued")
                .register(registry)
                .increment();
    }

    public void recordAsyncTaskSucceeded(String taskType) {
        Counter.builder("lightbox.async.task.succeeded")
                .tag("type", taskType != null ? taskType : "UNKNOWN")
                .description("Count of async tasks successfully completed")
                .register(registry)
                .increment();
    }

    public void recordAsyncTaskFailed(String taskType) {
        Counter.builder("lightbox.async.task.failed")
                .tag("type", taskType != null ? taskType : "UNKNOWN")
                .description("Count of async task execution failures")
                .register(registry)
                .increment();
    }

    public void recordAsyncTaskDead(String taskType) {
        Counter.builder("lightbox.async.task.dead")
                .tag("type", taskType != null ? taskType : "UNKNOWN")
                .description("Count of async tasks dead-lettered after max retries")
                .register(registry)
                .increment();
    }

    public void recordAsyncTaskLeaseRecovered() {
        Counter.builder("lightbox.async.task.lease_recovered")
                .description("Count of orphaned running async tasks recovered by lease timeout")
                .register(registry)
                .increment();
    }

    public void recordAgentTiming(Duration elapsed, boolean firstToken) {
        Timer.builder(firstToken ? "lightbox.agent.first.token" : "lightbox.agent.run.duration")
                .publishPercentileHistogram()
                .serviceLevelObjectives(
                        Duration.ofSeconds(1), Duration.ofSeconds(5), Duration.ofSeconds(30), Duration.ofSeconds(120))
                .register(registry)
                .record(elapsed);
    }

    public void recordAgentRunStarted(String triggerType) {
        Counter.builder("lightbox.agent.run.started")
                .tag("trigger", triggerType != null ? triggerType : "CHAT")
                .description("Count of agent runs started")
                .register(registry)
                .increment();
    }

    public void recordAgentRunSucceeded() {
        Counter.builder("lightbox.agent.run.succeeded")
                .description("Count of agent runs completed successfully")
                .register(registry)
                .increment();
    }

    public void recordAgentRunFailed() {
        Counter.builder("lightbox.agent.run.failed")
                .description("Count of agent runs failed")
                .register(registry)
                .increment();
    }

    public void recordAgentRunCancelled() {
        Counter.builder("lightbox.agent.run.cancelled")
                .description("Count of agent runs cancelled")
                .register(registry)
                .increment();
    }

    public void recordSearchQueryTime(Duration duration) {
        if (duration != null) {
            Timer.builder("lightbox.search.query.time")
                    .description("Duration of search queries")
                    .publishPercentileHistogram()
                    .serviceLevelObjectives(
                            Duration.ofMillis(50),
                            Duration.ofMillis(100),
                            Duration.ofMillis(500),
                            Duration.ofSeconds(1))
                    .register(registry)
                    .record(duration.toNanos(), TimeUnit.NANOSECONDS);
        }
    }

    public void recordCacheHit(String cacheName) {
        Counter.builder("lightbox.cache.hit")
                .tag("cache", cacheName != null ? cacheName : "default")
                .description("Count of cache hits")
                .register(registry)
                .increment();
    }

    public void recordCacheMiss(String cacheName) {
        Counter.builder("lightbox.cache.miss")
                .tag("cache", cacheName != null ? cacheName : "default")
                .description("Count of cache misses")
                .register(registry)
                .increment();
    }

    public void recordDemoSessionCleanupTime(Duration duration) {
        if (duration != null) {
            Timer.builder("lightbox.demo.session.cleanup.time")
                    .description("Duration of demo session cleanup execution")
                    .register(registry)
                    .record(duration.toNanos(), TimeUnit.NANOSECONDS);
        }
    }

    public void registerAsyncTaskBacklogGauge(Supplier<Number> backlogSupplier) {
        io.micrometer.core.instrument.Gauge.builder("lightbox.async.task.backlog", backlogSupplier)
                .description("Current backlog of pending async tasks")
                .register(registry);
    }

    public void registerDemoActiveSessionsGauge(Supplier<Number> activeSessionsSupplier) {
        io.micrometer.core.instrument.Gauge.builder("lightbox.demo.session.active", activeSessionsSupplier)
                .description("Count of currently active demo sessions")
                .register(registry);
    }
}
