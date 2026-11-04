package com.natsu.lightbox.service;

import static org.assertj.core.api.Assertions.*;

import com.natsu.lightbox.common.metrics.LightboxMetrics;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class LightboxMetricsTest {
    @Test
    void searchAndAgentLatencyExposeHistogramBucketsForPromqlQuantiles() {
        var registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        try {
            var metrics = new LightboxMetrics(registry);
            metrics.recordSearchQueryTime(Duration.ofMillis(100));
            metrics.recordAgentTiming(Duration.ofSeconds(1), true);
            metrics.recordAgentTiming(Duration.ofSeconds(5), false);
            assertThat(registry.scrape())
                    .contains(
                            "lightbox_search_query_time_seconds_bucket",
                            "lightbox_agent_first_token_seconds_bucket",
                            "lightbox_agent_run_duration_seconds_bucket");
            assertThat(registry.get("lightbox.agent.first.token").timer().count())
                    .isEqualTo(1);
            assertThat(registry.get("lightbox.agent.run.duration").timer().count())
                    .isEqualTo(1);
        } finally {
            registry.close();
        }
    }
}
