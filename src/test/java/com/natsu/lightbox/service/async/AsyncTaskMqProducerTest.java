package com.natsu.lightbox.service.async;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class AsyncTaskMqProducerTest {

    @Test
    void delayedNotificationNeverArrivesBeforeTheTaskIsDue() {
        assertThat(AsyncTaskMqProducer.delayLevelAtLeast(Duration.ZERO)).isZero();
        assertThat(AsyncTaskMqProducer.delayLevelAtLeast(Duration.ofMillis(1))).isEqualTo(1); // 1s
        assertThat(AsyncTaskMqProducer.delayLevelAtLeast(Duration.ofSeconds(30)))
                .isEqualTo(4); // 30s
        assertThat(AsyncTaskMqProducer.delayLevelAtLeast(Duration.ofSeconds(60)))
                .isEqualTo(5); // 1m
        assertThat(AsyncTaskMqProducer.delayLevelAtLeast(Duration.ofSeconds(61)))
                .isEqualTo(6); // 2m
        assertThat(AsyncTaskMqProducer.delayLevelAtLeast(Duration.ofDays(1))).isEqualTo(18); // capped at 2h
    }
}
