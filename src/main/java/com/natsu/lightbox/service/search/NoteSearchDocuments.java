package com.natsu.lightbox.service.search;

import com.natsu.lightbox.entity.NoteEntity;

public final class NoteSearchDocuments {

    private NoteSearchDocuments() {
    }

    public static NoteDocument from(NoteEntity noteEntity) {
        return NoteDocument.builder()
            .id(documentId(noteEntity.getId(), noteEntity.getUserId()))
            .noteId(noteEntity.getId())
            .userId(noteEntity.getUserId())
            .title(noteEntity.getTitle())
            .contentPlain(noteEntity.getContentPlain())
            .folderId(noteEntity.getFolderId())
            .pinned(noteEntity.getPinned())
            .updatedAt(noteEntity.getUpdatedAt())
            .build();
    }

    public static String documentId(Long noteId, Long userId) {
        return userId + "_" + noteId;
    }
}
