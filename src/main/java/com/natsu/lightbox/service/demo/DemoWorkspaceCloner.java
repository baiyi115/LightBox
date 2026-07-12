package com.natsu.lightbox.service.demo;

import com.natsu.lightbox.entity.AgentConversationEntity;
import com.natsu.lightbox.entity.AgentMessageEntity;
import com.natsu.lightbox.entity.FolderEntity;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.entity.NoteRevisionEntity;
import com.natsu.lightbox.entity.NoteShareEntity;
import com.natsu.lightbox.entity.NoteTagEntity;
import com.natsu.lightbox.entity.TagEntity;
import com.natsu.lightbox.mapper.AgentConversationMapper;
import com.natsu.lightbox.mapper.AgentMessageMapper;
import com.natsu.lightbox.mapper.FolderMapper;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.mapper.NoteRevisionMapper;
import com.natsu.lightbox.mapper.NoteShareMapper;
import com.natsu.lightbox.mapper.NoteTagMapper;
import com.natsu.lightbox.mapper.TagMapper;
import com.natsu.lightbox.service.ImageService;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

@Component
public class DemoWorkspaceCloner {

    private static final Pattern IMAGE_USER =
        Pattern.compile("(?:/api/public/files/)?note-images/(\\d+)/");

    private final FolderMapper folderMapper;
    private final NoteMapper noteMapper;
    private final TagMapper tagMapper;
    private final NoteTagMapper noteTagMapper;
    private final NoteRevisionMapper noteRevisionMapper;
    private final NoteShareMapper noteShareMapper;
    private final AgentConversationMapper conversationMapper;
    private final AgentMessageMapper messageMapper;
    private final DemoReferenceRewriter referenceRewriter;
    private final ImageService imageService;

    public DemoWorkspaceCloner(FolderMapper folderMapper,
                               NoteMapper noteMapper,
                               TagMapper tagMapper,
                               NoteTagMapper noteTagMapper,
                               NoteRevisionMapper noteRevisionMapper,
                               NoteShareMapper noteShareMapper,
                               AgentConversationMapper conversationMapper,
                               AgentMessageMapper messageMapper,
                               DemoReferenceRewriter referenceRewriter,
                               ImageService imageService) {
        this.folderMapper = folderMapper;
        this.noteMapper = noteMapper;
        this.tagMapper = tagMapper;
        this.noteTagMapper = noteTagMapper;
        this.noteRevisionMapper = noteRevisionMapper;
        this.noteShareMapper = noteShareMapper;
        this.conversationMapper = conversationMapper;
        this.messageMapper = messageMapper;
        this.referenceRewriter = referenceRewriter;
        this.imageService = imageService;
    }

    public DemoCloneResult clone(DemoWorkspaceSnapshot snapshot, Long userId) {
        copyReferencedImages(snapshot, userId);
        Map<String, Long> folderIds = insertFolders(snapshot, userId);
        Map<String, Long> tagIds = insertTags(snapshot, userId);
        Map<String, Long> noteIds = insertNotes(snapshot, userId, folderIds);
        restoreFolderParents(snapshot, folderIds);
        restoreNotes(snapshot, noteIds, folderIds, userId);
        insertNoteTags(snapshot, noteIds, tagIds);
        insertRevisions(snapshot, userId, noteIds, folderIds);
        insertShares(snapshot, userId, noteIds);
        Map<String, Long> conversationIds = insertConversations(snapshot, userId);
        insertMessages(snapshot, conversationIds, noteIds, folderIds, userId);
        return new DemoCloneResult(
            Map.copyOf(folderIds), Map.copyOf(tagIds), Map.copyOf(noteIds), Map.copyOf(conversationIds));
    }

    private void copyReferencedImages(DemoWorkspaceSnapshot snapshot, Long userId) {
        java.util.Set<Long> sourceUserIds = new java.util.LinkedHashSet<>();
        collectImageUsers(snapshot.notes().stream().map(DemoWorkspaceSnapshot.NoteItem::contentMd).toList(),
            sourceUserIds);
        collectImageUsers(snapshot.revisions().stream().map(DemoWorkspaceSnapshot.RevisionItem::contentMd).toList(),
            sourceUserIds);
        collectImageUsers(snapshot.messages().stream().map(DemoWorkspaceSnapshot.MessageItem::content).toList(),
            sourceUserIds);
        String targetPrefix = imageService.imagePrefix() + "/" + userId + "/";
        for (Long sourceUserId : sourceUserIds) {
            if (sourceUserId == null || sourceUserId.equals(userId)) {
                continue;
            }
            imageService.copyByPrefix(imageService.imagePrefix() + "/" + sourceUserId + "/", targetPrefix);
        }
    }

    private void collectImageUsers(java.util.List<String> contents, java.util.Set<Long> sourceUserIds) {
        for (String content : contents) {
            if (content == null || content.isBlank()) {
                continue;
            }
            Matcher matcher = IMAGE_USER.matcher(content);
            while (matcher.find()) {
                sourceUserIds.add(Long.valueOf(matcher.group(1)));
            }
        }
    }

    private Map<String, Long> insertFolders(DemoWorkspaceSnapshot snapshot, Long userId) {
        Map<String, Long> ids = new LinkedHashMap<>();
        for (DemoWorkspaceSnapshot.FolderItem item : snapshot.folders()) {
            FolderEntity entity = new FolderEntity();
            entity.setUserId(userId);
            entity.setName(item.name());
            entity.setSortOrder(item.sortOrder());
            folderMapper.insert(entity);
            ids.put(item.key(), entity.getId());
        }
        return ids;
    }

    private Map<String, Long> insertTags(DemoWorkspaceSnapshot snapshot, Long userId) {
        Map<String, Long> ids = new LinkedHashMap<>();
        for (DemoWorkspaceSnapshot.TagItem item : snapshot.tags()) {
            TagEntity entity = new TagEntity();
            entity.setUserId(userId);
            entity.setName(item.name());
            entity.setColor(item.color());
            tagMapper.insert(entity);
            ids.put(item.key(), entity.getId());
        }
        return ids;
    }

    private Map<String, Long> insertNotes(DemoWorkspaceSnapshot snapshot,
                                          Long userId,
                                          Map<String, Long> folderIds) {
        Map<String, Long> ids = new LinkedHashMap<>();
        for (DemoWorkspaceSnapshot.NoteItem item : snapshot.notes()) {
            NoteEntity entity = new NoteEntity();
            entity.setUserId(userId);
            entity.setTitle(item.title());
            entity.setContentMd(item.contentMd());
            entity.setContentPlain(item.contentPlain());
            entity.setFolderId(folderIds.get(item.folderKey()));
            entity.setSortOrder(item.sortOrder());
            entity.setPinned(item.pinned());
            entity.setSummary(item.summary());
            entity.setCreatedAt(item.createdAt());
            entity.setUpdatedAt(item.updatedAt());
            noteMapper.insert(entity);
            ids.put(item.key(), entity.getId());
        }
        return ids;
    }

    private void restoreFolderParents(DemoWorkspaceSnapshot snapshot, Map<String, Long> folderIds) {
        for (DemoWorkspaceSnapshot.FolderItem item : snapshot.folders()) {
            Long parentId = folderIds.get(item.parentKey());
            if (parentId == null) {
                continue;
            }
            FolderEntity entity = new FolderEntity();
            entity.setId(folderIds.get(item.key()));
            entity.setParentId(parentId);
            folderMapper.updateById(entity);
        }
    }

    private void restoreNotes(DemoWorkspaceSnapshot snapshot,
                              Map<String, Long> noteIds,
                              Map<String, Long> folderIds,
                              Long userId) {
        for (DemoWorkspaceSnapshot.NoteItem item : snapshot.notes()) {
            NoteEntity entity = new NoteEntity();
            entity.setId(noteIds.get(item.key()));
            entity.setParentId(noteIds.get(item.parentKey()));
            entity.setFolderId(folderIds.get(item.folderKey()));
            entity.setContentMd(referenceRewriter.rewriteMarkdown(item.contentMd(), noteIds, userId));
            noteMapper.updateById(entity);
        }
    }

    private void insertNoteTags(DemoWorkspaceSnapshot snapshot,
                                Map<String, Long> noteIds,
                                Map<String, Long> tagIds) {
        for (DemoWorkspaceSnapshot.NoteTagItem item : snapshot.noteTags()) {
            Long noteId = noteIds.get(item.noteKey());
            Long tagId = tagIds.get(item.tagKey());
            if (noteId == null || tagId == null) {
                continue;
            }
            NoteTagEntity entity = new NoteTagEntity();
            entity.setNoteId(noteId);
            entity.setTagId(tagId);
            noteTagMapper.insert(entity);
        }
    }

    private void insertRevisions(DemoWorkspaceSnapshot snapshot,
                                 Long userId,
                                 Map<String, Long> noteIds,
                                 Map<String, Long> folderIds) {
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
            entity.setContentMd(referenceRewriter.rewriteMarkdown(item.contentMd(), noteIds, userId));
            entity.setContentPlain(item.contentPlain());
            entity.setFolderId(folderIds.get(item.folderKey()));
            entity.setParentId(noteIds.get(item.parentKey()));
            entity.setSortOrder(item.sortOrder());
            entity.setPinned(item.pinned());
            entity.setCreatedAt(item.createdAt());
            noteRevisionMapper.insert(entity);
        }
    }

    private void insertShares(DemoWorkspaceSnapshot snapshot, Long userId, Map<String, Long> noteIds) {
        LocalDateTime now = LocalDateTime.now();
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
            noteShareMapper.insert(entity);
        }
    }

    private Map<String, Long> insertConversations(DemoWorkspaceSnapshot snapshot, Long userId) {
        Map<String, Long> ids = new LinkedHashMap<>();
        for (DemoWorkspaceSnapshot.ConversationItem item : snapshot.conversations()) {
            AgentConversationEntity entity = new AgentConversationEntity();
            entity.setUserId(userId);
            entity.setTitle(item.title());
            entity.setStatus(item.status());
            entity.setCreatedAt(item.createdAt());
            entity.setUpdatedAt(item.updatedAt());
            entity.setArchivedAt(item.archivedAt());
            conversationMapper.insert(entity);
            ids.put(item.key(), entity.getId());
        }
        return ids;
    }

    private void insertMessages(DemoWorkspaceSnapshot snapshot,
                                Map<String, Long> conversationIds,
                                Map<String, Long> noteIds,
                                Map<String, Long> folderIds,
                                Long userId) {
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
            entity.setMetadataJson(referenceRewriter.rewriteMetadata(item.metadataJson(), noteIds, folderIds));
            entity.setCreatedAt(item.createdAt());
            entity.setUpdatedAt(item.updatedAt());
            messageMapper.insert(entity);
        }
    }
}
