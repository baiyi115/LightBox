package com.natsu.lightbox.service.async;

/** A deliberate no-op is terminal, but must not be reported as generated content. */
public class TaskSkippedException extends RuntimeException {
    public TaskSkippedException(String reason) {
        super(reason);
    }
}
