package com.natsu.lightbox.service.async;

import com.natsu.lightbox.common.ContentFingerprint;
import com.natsu.lightbox.entity.AsyncTaskEntity;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.service.ai.AiConfigService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Preconditions shared by the note AI handlers. Each failed check is a
 * deliberate skip, not an error: retrying would not change the outcome.
 */
@Component
@RequiredArgsConstructor
class NoteTaskGuard {

    private final NoteMapper noteMapper;
    private final AiConfigService aiConfigService;

    /** The task's note, if it still exists, belongs to the task's user and is not in the trash. */
    NoteEntity ownedNote(AsyncTaskEntity task) {
        NoteEntity note = noteMapper.selectById(task.getAggregateId());
        if (note == null || note.getDeletedAt() != null || !task.getUserId().equals(note.getUserId())) {
            throw new TaskSkippedException("Note missing, deleted or foreign");
        }
        return note;
    }

    /**
     * {@link #ownedNote} plus: the content still matches what was enqueued
     * (a newer edit has its own pending row), AI is on, and there is text.
     * A null task fingerprint comes from a manual retry and accepts any content.
     */
    NoteEntity currentNoteForModel(AsyncTaskEntity task) {
        NoteEntity note = ownedNote(task);
        if (task.getFingerprint() != null && !task.getFingerprint().equals(ContentFingerprint.of(note))) {
            throw new TaskSkippedException("Note content changed after the task was enqueued");
        }
        if (!aiConfigService.isAiEnabled()) {
            throw new TaskSkippedException("AI is disabled");
        }
        if (isBlank(note.getTitle()) && isBlank(note.getContentPlain())) {
            throw new TaskSkippedException("Note is empty");
        }
        return note;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
