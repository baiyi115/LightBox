package com.natsu.lightbox.common.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class JvmMemoryBudgetMonitorTest {

    @Test
    void parsesJvmMemorySizes() {
        assertThat(JvmMemoryBudgetMonitor.parseSize("192m")).isEqualTo(192L * 1024 * 1024);
        assertThat(JvmMemoryBudgetMonitor.parseSize("96M")).isEqualTo(96L * 1024 * 1024);
        assertThat(JvmMemoryBudgetMonitor.parseSize("1g")).isEqualTo(1024L * 1024 * 1024);
        assertThat(JvmMemoryBudgetMonitor.parseSize("2048k")).isEqualTo(2048L * 1024);
        assertThat(JvmMemoryBudgetMonitor.parseSize("1048576")).isEqualTo(1048576L);
    }

    @Test
    void rejectsValuesThatAreNotSizes() {
        assertThat(JvmMemoryBudgetMonitor.parseSize(null)).isEqualTo(-1);
        assertThat(JvmMemoryBudgetMonitor.parseSize("")).isEqualTo(-1);
        assertThat(JvmMemoryBudgetMonitor.parseSize("abc")).isEqualTo(-1);
        assertThat(JvmMemoryBudgetMonitor.parseSize("-5m")).isEqualTo(-1);
        assertThat(JvmMemoryBudgetMonitor.parseSize("12x")).isEqualTo(-1);
    }

    @Test
    void warnsOnlyOnceTheUsedShareIsHighEnough() {
        assertThat(JvmMemoryBudgetMonitor.bandOf(84, 100)).isEqualTo(0);
        assertThat(JvmMemoryBudgetMonitor.bandOf(85, 100)).isEqualTo(1);
        assertThat(JvmMemoryBudgetMonitor.bandOf(94, 100)).isEqualTo(1);
        assertThat(JvmMemoryBudgetMonitor.bandOf(95, 100)).isEqualTo(2);
    }

    @Test
    void recommendsALimitThatCanHoldTheMeasuredClassSet() {
        // 96 MB was the production cap that aborted once the AI path had loaded its classes.
        assertThat(JvmMemoryBudgetMonitor.MIN_SOUND_LIMIT_BYTES).isGreaterThan(96L * 1024 * 1024);
        assertThat(JvmMemoryBudgetMonitor.ratioText(90L * 1024 * 1024, 192L * 1024 * 1024))
                .isEqualTo("47%");
    }

    @Test
    void readsMetaspaceUsageFromTheRunningJvm() {
        assertThat(JvmMemoryBudgetMonitor.metaspaceUsedBytes()).isPositive();
        assertThat(new JvmMemoryBudgetMonitor(null).usageRatio()).isNotNaN();
    }
}
