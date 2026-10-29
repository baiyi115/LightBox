package com.natsu.lightbox.service.async;

public enum AsyncTaskStatus {
    PENDING,
    RUNNING,
    RETRY_WAIT,
    SUCCEEDED,
    SKIPPED,
    DEAD
}
