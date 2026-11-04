package com.natsu.lightbox.service.async;

import java.util.List;

public enum AsyncTaskType {
    /** One chat-model call that writes note.summary. */
    AI_SUMMARY,
    /** One chat-model call that applies recommended tags; only enqueued when auto-apply is on. */
    AI_TAGS,
    /** Embeds the note into the Redis vector snapshot. */
    VECTOR_INDEX,
    RESOURCE_CLEANUP;

    /** Note-scoped tasks a user may retry from the note's task list. */
    public static final List<String> USER_RETRYABLE =
        List.of(AI_SUMMARY.name(), AI_TAGS.name(), VECTOR_INDEX.name());
}
