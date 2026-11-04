package com.natsu.lightbox.common;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Slf4j
@Component
public class AfterCommitExecutor {

    public void execute(String taskName, Runnable task) {
        if (task == null) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()
                && TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    runTask(taskName, task);
                }
            });
            return;
        }
        runTask(taskName, task);
    }

    private void runTask(String taskName, Runnable task) {
        try {
            task.run();
        } catch (Exception ex) {
            log.warn("After-commit task failed, task={}", taskName, ex);
        }
    }
}
