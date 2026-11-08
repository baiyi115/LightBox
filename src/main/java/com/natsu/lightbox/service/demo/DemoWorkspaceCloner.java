package com.natsu.lightbox.service.demo;

import com.natsu.lightbox.common.MarkdownUtils;
import com.natsu.lightbox.entity.AgentConversationEntity;
import com.natsu.lightbox.entity.AgentMessageEntity;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.entity.NoteRevisionEntity;
import com.natsu.lightbox.entity.NoteShareEntity;
import com.natsu.lightbox.entity.NoteTagEntity;
import com.natsu.lightbox.entity.TagEntity;
import com.natsu.lightbox.mapper.AgentConversationMapper;
import com.natsu.lightbox.mapper.AgentMessageMapper;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.mapper.NoteRevisionMapper;
import com.natsu.lightbox.mapper.NoteShareMapper;
import com.natsu.lightbox.mapper.NoteTagMapper;
import com.natsu.lightbox.mapper.TagMapper;
import com.natsu.lightbox.service.NoteLinkService;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.stereotype.Component;

@Component
public class DemoWorkspaceCloner {

    /**
     * Rows per statement. Inserts carry the page body, and the hierarchy pass
     * carries the body twice (original plus rewritten), so the chunk stays small
     * enough to keep each statement well under MySQL's packet limit.
     */
    private static final int INSERT_BATCH = 200;

    private static final int UPDATE_BATCH = 100;

    private final NoteMapper noteMapper;
    private final TagMapper tagMapper;
    private final NoteTagMapper noteTagMapper;
    private final NoteRevisionMapper noteRevisionMapper;
    private final NoteShareMapper noteShareMapper;
    private final AgentConversationMapper conversationMapper;
    private final AgentMessageMapper messageMapper;
    private final DemoReferenceRewriter referenceRewriter;
    private final DemoResources resources;
    private final NoteLinkService noteLinkService;

    public DemoWorkspaceCloner(
            NoteMapper noteMapper,
            TagMapper tagMapper,
            NoteTagMapper noteTagMapper,
            NoteRevisionMapper noteRevisionMapper,
            NoteShareMapper noteShareMapper,
            AgentConversationMapper conversationMapper,
            AgentMessageMapper messageMapper,
            DemoReferenceRewriter referenceRewriter,
            DemoResources resources,
            NoteLinkService noteLinkService) {
        this.noteMapper = noteMapper;
        this.tagMapper = tagMapper;
        this.noteTagMapper = noteTagMapper;
        this.noteRevisionMapper = noteRevisionMapper;
        this.noteShareMapper = noteShareMapper;
        this.conversationMapper = conversationMapper;
        this.messageMapper = messageMapper;
        this.referenceRewriter = referenceRewriter;
        this.resources = resources;
        this.noteLinkService = noteLinkService;
    }

    public DemoCloneResult clone(DemoWorkspaceSnapshot snapshot, Long userId) {
        return clonePrepared(resources.prepare(snapshot, userId, false), userId);
    }

    /**
     * Clones a snapshot whose image paths already point at this workspace.
     *
     * <p>Every table is written in multi-row statements: a two-thousand-page
     * clone used to cost one insert (and one hierarchy update) per page, which is
     * what turned a release clone into a multi-minute request.
     */
    public DemoCloneResult clonePrepared(DemoWorkspaceSnapshot snapshot, Long userId) {
        Map<String, Long> folderIds = insertLegacyFolderPages(snapshot, userId);
        Map<String, Long> tagIds = insertTags(snapshot, userId);
        Map<String, Long> noteIds = insertNotes(snapshot, userId);
        restoreHierarchy(snapshot, noteIds, folderIds, userId);
        insertNoteTags(snapshot, noteIds, tagIds);
        insertRevisions(snapshot, userId, noteIds, folderIds);
        insertShares(snapshot, userId, noteIds);
        Map<String, Long> conversationIds = insertConversations(snapshot, userId);
        insertMessages(snapshot, conversationIds, noteIds, userId);
        // Notes are inserted directly, so resolve their wiki links once here.
        noteLinkService.rebuildForUser(userId);
        return new DemoCloneResult(
                Map.copyOf(folderIds), Map.copyOf(tagIds), Map.copyOf(noteIds), Map.copyOf(conversationIds));
    }

    /**
     * Releases published under the old folder model still carry a folder list.
     * Each folder becomes an empty page so those releases stay navigable; new
     * releases have no folders and this method is a no-op.
     */
    private Map<String, Long> insertLegacyFolderPages(DemoWorkspaceSnapshot snapshot, Long userId) {
        Map<String, Long> ids = new LinkedHashMap<>();
        LocalDateTime now = LocalDateTime.now();
        List<DemoWorkspaceSnapshot.FolderItem> folders = snapshot.folders();
        for (int start = 0; start < folders.size(); start += INSERT_BATCH) {
            int end = Math.min(folders.size(), start + INSERT_BATCH);
            List<NoteEntity> rows = new ArrayList<>(end - start);
            for (int index = start; index < end; index++) {
                DemoWorkspaceSnapshot.FolderItem item = folders.get(index);
                NoteEntity entity = new NoteEntity();
                entity.setUserId(userId);
                entity.setTitle(item.name());
                entity.setContentMd("");
                entity.setContentPlain("");
                entity.setSortOrder(item.sortOrder());
                entity.setPinned(false);
                entity.setCreatedAt(now);
                entity.setUpdatedAt(now);
                rows.add(entity);
            }
            noteMapper.insertCloneBatch(rows);
            mapGeneratedIds(folders, start, rows, ids, DemoWorkspaceSnapshot.FolderItem::key, NoteEntity::getId);
        }
        return ids;
    }

    private Map<String, Long> insertTags(DemoWorkspaceSnapshot snapshot, Long userId) {
        Map<String, Long> ids = new LinkedHashMap<>();
        List<DemoWorkspaceSnapshot.TagItem> tags = snapshot.tags();
        for (int start = 0; start < tags.size(); start += INSERT_BATCH) {
            int end = Math.min(tags.size(), start + INSERT_BATCH);
            List<TagEntity> rows = new ArrayList<>(end - start);
            for (int index = start; index < end; index++) {
                DemoWorkspaceSnapshot.TagItem item = tags.get(index);
                TagEntity entity = new TagEntity();
                entity.setUserId(userId);
                entity.setName(item.name());
                entity.setColor(item.color());
                rows.add(entity);
            }
            tagMapper.insertBatch(rows);
            mapGeneratedIds(tags, start, rows, ids, DemoWorkspaceSnapshot.TagItem::key, TagEntity::getId);
        }
        return ids;
    }

    private Map<String, Long> insertNotes(DemoWorkspaceSnapshot snapshot, Long userId) {
        Map<String, Long> ids = new LinkedHashMap<>();
        List<DemoWorkspaceSnapshot.NoteItem> notes = snapshot.notes();
        for (int start = 0; start < notes.size(); start += INSERT_BATCH) {
            int end = Math.min(notes.size(), start + INSERT_BATCH);
            List<NoteEntity> rows = new ArrayList<>(end - start);
            for (int index = start; index < end; index++) {
                DemoWorkspaceSnapshot.NoteItem item = notes.get(index);
                NoteEntity entity = new NoteEntity();
                entity.setUserId(userId);
                entity.setTitle(item.title());
                entity.setContentMd(item.contentMd());
                entity.setContentPlain(item.contentPlain());
                entity.setSortOrder(item.sortOrder());
                entity.setPinned(item.pinned());
                entity.setSummary(item.summary());
                entity.setIcon(item.icon());
                entity.setCover(item.cover());
                entity.setCreatedAt(item.createdAt());
                entity.setUpdatedAt(item.updatedAt());
                rows.add(entity);
            }
            noteMapper.insertCloneBatch(rows);
            mapGeneratedIds(notes, start, rows, ids, DemoWorkspaceSnapshot.NoteItem::key, NoteEntity::getId);
        }
        return ids;
    }

    /**
     * MySQL returns one generated key per inserted row, in VALUES order, which is
     * what makes the template-key mapping exact. Failing loudly beats writing a
     * workspace whose links and parent ids point at the wrong pages.
     */
    private static <T, R> void mapGeneratedIds(
            List<T> items,
            int start,
            List<R> rows,
            Map<String, Long> ids,
            Function<T, String> key,
            Function<R, Long> idOf) {
        for (int offset = 0; offset < rows.size(); offset++) {
            Long generatedId = idOf.apply(rows.get(offset));
            if (generatedId == null) {
                throw new IllegalStateException("Batch insert did not return generated ids");
            }
            ids.put(key.apply(items.get(start + offset)), generatedId);
        }
    }

    private void restoreHierarchy(
            DemoWorkspaceSnapshot snapshot, Map<String, Long> noteIds, Map<String, Long> folderIds, Long userId) {
        List<NoteEntity> updates = new ArrayList<>();
        for (DemoWorkspaceSnapshot.FolderItem item : snapshot.folders()) {
            Long parentId = folderIds.get(item.parentKey());
            if (parentId == null) {
                continue;
            }
            NoteEntity entity = new NoteEntity();
            entity.setId(folderIds.get(item.key()));
            entity.setParentId(parentId);
            entity.setContentMd("");
            entity.setContentPlain("");
            updates.add(entity);
        }
        for (DemoWorkspaceSnapshot.NoteItem item : snapshot.notes()) {
            Long parentId = pageParent(item.parentKey(), item.folderKey(), noteIds, folderIds);
            String rewritten = referenceRewriter.rewriteMarkdown(item.contentMd(), noteIds, userId);
            if (parentId == null && Objects.equals(rewritten, item.contentMd())) {
                // Nothing to change: the row was inserted with its final content.
                continue;
            }
            NoteEntity entity = new NoteEntity();
            entity.setId(noteIds.get(item.key()));
            entity.setParentId(parentId);
            entity.setContentMd(rewritten);
            entity.setContentPlain(plainTextAfterRewrite(item.contentMd(), item.contentPlain(), rewritten));
            updates.add(entity);
        }
        for (int start = 0; start < updates.size(); start += UPDATE_BATCH) {
            noteMapper.updateCloneHierarchy(
                    updates.subList(start, Math.min(updates.size(), start + UPDATE_BATCH)), userId);
        }
    }

    private String plainTextAfterRewrite(String original, String plain, String rewritten) {
        return Objects.equals(original, rewritten) ? plain : MarkdownUtils.toPlainText(rewritten);
    }

    /** A v1 note hung off a folder; that folder's page is the note's parent now. */
    private Long pageParent(
            String parentKey, String folderKey, Map<String, Long> noteIds, Map<String, Long> folderIds) {
        Long parentId = noteIds.get(parentKey);
        return parentId != null ? parentId : folderIds.get(folderKey);
    }

    private void insertNoteTags(DemoWorkspaceSnapshot snapshot, Map<String, Long> noteIds, Map<String, Long> tagIds) {
        List<NoteTagEntity> rows = new ArrayList<>();
        for (DemoWorkspaceSnapshot.NoteTagItem item : snapshot.noteTags()) {
            Long noteId = noteIds.get(item.noteKey());
            Long tagId = tagIds.get(item.tagKey());
            if (noteId == null || tagId == null) {
                continue;
            }
            NoteTagEntity entity = new NoteTagEntity();
            entity.setNoteId(noteId);
            entity.setTagId(tagId);
            rows.add(entity);
            if (rows.size() >= INSERT_BATCH) {
                noteTagMapper.insertBatch(rows);
                rows = new ArrayList<>(INSERT_BATCH);
            }
        }
        if (!rows.isEmpty()) {
            noteTagMapper.insertBatch(rows);
        }
    }

    private void insertRevisions(
            DemoWorkspaceSnapshot snapshot, Long userId, Map<String, Long> noteIds, Map<String, Long> folderIds) {
        List<NoteRevisionEntity> rows = new ArrayList<>();
        for (DemoWorkspaceSnapshot.RevisionItem item : snapshot.revisions()) {
            Long noteId = noteIds.get(item.noteKey());
            if (noteId == null) {
                continue;
            }
            NoteRevisionEntity entity = new NoteRevisionEntity();
            entity.setNoteId(noteId);
            entity.setUserId(userId);
            entity.setVersionNo(item.versionNo());
            entity.setTitle(item.title());
            String rewritten = referenceRewriter.rewriteMarkdown(item.contentMd(), noteIds, userId);
            entity.setContentMd(rewritten);
            entity.setContentPlain(plainTextAfterRewrite(item.contentMd(), item.contentPlain(), rewritten));
            entity.setParentId(pageParent(item.parentKey(), item.folderKey(), noteIds, folderIds));
            entity.setSortOrder(item.sortOrder());
            entity.setPinned(item.pinned());
            entity.setCreatedAt(item.createdAt());
            rows.add(entity);
            if (rows.size() >= INSERT_BATCH) {
                noteRevisionMapper.insertBatch(rows);
                rows = new ArrayList<>(INSERT_BATCH);
            }
        }
        if (!rows.isEmpty()) {
            noteRevisionMapper.insertBatch(rows);
        }
    }

    private void insertShares(DemoWorkspaceSnapshot snapshot, Long userId, Map<String, Long> noteIds) {
        LocalDateTime now = LocalDateTime.now();
        List<NoteShareEntity> rows = new ArrayList<>();
        for (DemoWorkspaceSnapshot.ShareItem item : snapshot.shares()) {
            Long noteId = noteIds.get(item.noteKey());
            if (noteId == null) {
                continue;
            }
            NoteShareEntity entity = new NoteShareEntity();
            entity.setNoteId(noteId);
            entity.setUserId(userId);
            entity.setToken(UUID.randomUUID().toString().replace("-", ""));
            entity.setEnabled(item.enabled());
            entity.setExpiresAt(item.expiresAt());
            entity.setCreatedAt(now);
            entity.setUpdatedAt(now);
            rows.add(entity);
        }
        if (!rows.isEmpty()) {
            noteShareMapper.insertBatch(rows);
        }
    }

    private Map<String, Long> insertConversations(DemoWorkspaceSnapshot snapshot, Long userId) {
        Map<String, Long> ids = new LinkedHashMap<>();
        List<DemoWorkspaceSnapshot.ConversationItem> conversations = snapshot.conversations();
        for (int start = 0; start < conversations.size(); start += INSERT_BATCH) {
            int end = Math.min(conversations.size(), start + INSERT_BATCH);
            List<AgentConversationEntity> rows = new ArrayList<>(end - start);
            for (int index = start; index < end; index++) {
                DemoWorkspaceSnapshot.ConversationItem item = conversations.get(index);
                AgentConversationEntity entity = new AgentConversationEntity();
                entity.setUserId(userId);
                entity.setTitle(item.title());
                entity.setStatus(item.status());
                entity.setCreatedAt(item.createdAt());
                entity.setUpdatedAt(item.updatedAt());
                entity.setArchivedAt(item.archivedAt());
                rows.add(entity);
            }
            conversationMapper.insertBatch(rows);
            mapGeneratedIds(
                    conversations,
                    start,
                    rows,
                    ids,
                    DemoWorkspaceSnapshot.ConversationItem::key,
                    AgentConversationEntity::getId);
        }
        return ids;
    }

    private void insertMessages(
            DemoWorkspaceSnapshot snapshot, Map<String, Long> conversationIds, Map<String, Long> noteIds, Long userId) {
        List<AgentMessageEntity> rows = new ArrayList<>();
        for (DemoWorkspaceSnapshot.MessageItem item : snapshot.messages()) {
            Long conversationId = conversationIds.get(item.conversationKey());
            if (conversationId == null) {
                continue;
            }
            AgentMessageEntity entity = new AgentMessageEntity();
            entity.setConversationId(conversationId);
            entity.setRole(item.role());
            entity.setContent(referenceRewriter.rewriteMarkdown(item.content(), noteIds, userId));
            entity.setStatus(item.status());
            entity.setToolName(item.toolName());
            entity.setMetadataJson(legacyMetadata(item.metadataJson(), noteIds));
            entity.setCreatedAt(item.createdAt());
            entity.setUpdatedAt(item.updatedAt());
            rows.add(entity);
            if (rows.size() >= INSERT_BATCH) {
                messageMapper.insertBatch(rows);
                rows = new ArrayList<>(INSERT_BATCH);
            }
        }
        if (!rows.isEmpty()) {
            messageMapper.insertBatch(rows);
        }
    }

    /**
     * Old tool metadata may point at a folder that only exists as a page after
     * cloning. Folder ids are not part of the model anymore, so the stale field
     * is dropped rather than left pointing at an unrelated note.
     */
    private String legacyMetadata(String metadataJson, Map<String, Long> noteIds) {
        return referenceRewriter.rewriteMetadata(metadataJson, noteIds);
    }
}
