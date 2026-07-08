package com.natsu.lightbox.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class AfterCommitExecutorTest {

    private final AfterCommitExecutor afterCommitExecutor = new AfterCommitExecutor();

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    @Test
    void shouldRunImmediatelyWhenNoTransactionIsActive() {
        AtomicInteger counter = new AtomicInteger();

        afterCommitExecutor.execute("immediate", counter::incrementAndGet);

        assertThat(counter.get()).isEqualTo(1);
    }

    @Test
    void shouldDelayExecutionUntilAfterCommitWhenTransactionIsActive() {
        AtomicInteger counter = new AtomicInteger();
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);

        afterCommitExecutor.execute("after-commit", counter::incrementAndGet);

        assertThat(counter.get()).isZero();
        for (TransactionSynchronization synchronization : TransactionSynchronizationManager.getSynchronizations()) {
            synchronization.afterCommit();
        }
        assertThat(counter.get()).isEqualTo(1);
    }
}
