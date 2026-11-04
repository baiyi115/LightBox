package com.natsu.lightbox.service.demo;

import java.time.LocalDateTime;
import java.util.List;

public record DemoWorkspaceSnapshot(
        int schemaVersion,
        // Only releases published before folders became pages use this list; their
        // folders are replayed as empty pages when cloned. New releases leave it empty.
        List<FolderItem> folders,
        List<TagItem> tags,
        List<NoteItem> notes,
        List<NoteTagItem> noteTags,
        List<RevisionItem> revisions,
        List<ShareItem> shares,
        List<ConversationItem> conversations,
        List<MessageItem> messages) {
    public record FolderItem(String key, String name, String parentKey, int sortOrder) {}

    public record TagItem(String key, String name, String color) {}

    public record NoteItem(
            String key,
            String title,
            String contentMd,
            String contentPlain,
            String folderKey,
            String parentKey,
            int sortOrder,
            boolean pinned,
            String summary,
            LocalDateTime createdAt,
            LocalDateTime updatedAt,
            String icon,
            String cover) {}

    public record NoteTagItem(String noteKey, String tagKey) {}

    public record RevisionItem(
            String noteKey,
            int versionNo,
            String title,
            String contentMd,
            String contentPlain,
            String folderKey,
            String parentKey,
            int sortOrder,
            boolean pinned,
            LocalDateTime createdAt) {}

    public record ShareItem(String noteKey, boolean enabled, LocalDateTime expiresAt) {}

    public record ConversationItem(
            String key,
            String title,
            String status,
            LocalDateTime createdAt,
            LocalDateTime updatedAt,
            LocalDateTime archivedAt) {}

    public record MessageItem(
            String conversationKey,
            String role,
            String content,
            String status,
            String toolName,
            String metadataJson,
            LocalDateTime createdAt,
            LocalDateTime updatedAt) {}
}
