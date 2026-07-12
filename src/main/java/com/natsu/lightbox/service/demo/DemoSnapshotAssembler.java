package com.natsu.lightbox.service.demo;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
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
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class DemoSnapshotAssembler {

    private static final int SCHEMA_VERSION = 1;

    private final FolderMapper folderMapper;
    private final NoteMapper noteMapper;
    private final TagMapper tagMapper;
    private final NoteTagMapper noteTagMapper;
    private final NoteRevisionMapper noteRevisionMapper;
    private final NoteShareMapper noteShareMapper;
    private final AgentConversationMapper conversationMapper;
    private final AgentMessageMapper messageMapper;

    public DemoSnapshotAssembler(FolderMapper folderMapper,
                                 NoteMapper noteMapper,
                                 TagMapper tagMapper,
                                 NoteTagMapper noteTagMapper,
                                 NoteRevisionMapper noteRevisionMapper,
                                 NoteShareMapper noteShareMapper,
                                 AgentConversationMapper conversationMapper,
                                 AgentMessageMapper messageMapper) {
        this.folderMapper = folderMapper;
        this.noteMapper = noteMapper;
        this.tagMapper = tagMapper;
        this.noteTagMapper = noteTagMapper;
        this.noteRevisionMapper = noteRevisionMapper;
        this.noteShareMapper = noteShareMapper;
        this.conversationMapper = conversationMapper;
        this.messageMapper = messageMapper;
    }

    public DemoWorkspaceSnapshot capture(Long userId) {
        List<FolderEntity> folders = folderMapper.selectList(new LambdaQueryWrapper<FolderEntity>()
            .eq(FolderEntity::getUserId, userId)
            .orderByAsc(FolderEntity::getId));
        List<NoteEntity> notes = noteMapper.selectList(new LambdaQueryWrapper<NoteEntity>()
            .eq(NoteEntity::getUserId, userId)
            .isNull(NoteEntity::getDeletedAt)
            .orderByAsc(NoteEntity::getId));
        List<TagEntity> tags = tagMapper.selectList(new LambdaQueryWrapper<TagEntity>()
            .eq(TagEntity::getUserId, userId)
            .orderByAsc(TagEntity::getId));
        List<Long> noteIds = notes.stream().map(NoteEntity::getId).toList();
        List<NoteTagEntity> noteTags = noteIds.isEmpty() ? List.of()
            : noteTagMapper.selectList(new LambdaQueryWrapper<NoteTagEntity>()
                .in(NoteTagEntity::getNoteId, noteIds));
        List<NoteRevisionEntity> revisions = noteRevisionMapper.selectList(
            new LambdaQueryWrapper<NoteRevisionEntity>()
                .eq(NoteRevisionEntity::getUserId, userId)
                .orderByAsc(NoteRevisionEntity::getNoteId, NoteRevisionEntity::getVersionNo));
        List<NoteShareEntity> shares = noteShareMapper.selectList(new LambdaQueryWrapper<NoteShareEntity>()
            .eq(NoteShareEntity::getUserId, userId)
            .orderByAsc(NoteShareEntity::getNoteId));
        List<AgentConversationEntity> conversations = conversationMapper.selectList(
            new LambdaQueryWrapper<AgentConversationEntity>()
                .eq(AgentConversationEntity::getUserId, userId)
                .orderByAsc(AgentConversationEntity::getId));
        List<Long> conversationIds = conversations.stream().map(AgentConversationEntity::getId).toList();
        List<AgentMessageEntity> messages = conversationIds.isEmpty() ? List.of()
            : messageMapper.selectList(new LambdaQueryWrapper<AgentMessageEntity>()
                .in(AgentMessageEntity::getConversationId, conversationIds)
                .orderByAsc(AgentMessageEntity::getId));

        return new DemoWorkspaceSnapshot(
            SCHEMA_VERSION,
            folders.stream().map(this::folderItem).toList(),
            tags.stream().map(this::tagItem).toList(),
            notes.stream().map(this::noteItem).toList(),
            noteTags.stream().map(this::noteTagItem).toList(),
            revisions.stream().map(this::revisionItem).toList(),
            shares.stream().map(this::shareItem).toList(),
            conversations.stream().map(this::conversationItem).toList(),
            messages.stream().map(this::messageItem).toList()
        );
    }

    private DemoWorkspaceSnapshot.FolderItem folderItem(FolderEntity entity) {
        return new DemoWorkspaceSnapshot.FolderItem(
            folderKey(entity.getId()), entity.getName(), folderKey(entity.getParentId()), value(entity.getSortOrder()));
    }

    private DemoWorkspaceSnapshot.TagItem tagItem(TagEntity entity) {
        return new DemoWorkspaceSnapshot.TagItem(tagKey(entity.getId()), entity.getName(), entity.getColor());
    }

    private DemoWorkspaceSnapshot.NoteItem noteItem(NoteEntity entity) {
        return new DemoWorkspaceSnapshot.NoteItem(
            noteKey(entity.getId()), entity.getTitle(), entity.getContentMd(), entity.getContentPlain(),
            folderKey(entity.getFolderId()), noteKey(entity.getParentId()), value(entity.getSortOrder()),
            Boolean.TRUE.equals(entity.getPinned()), entity.getSummary(), entity.getCreatedAt(), entity.getUpdatedAt());
    }

    private DemoWorkspaceSnapshot.NoteTagItem noteTagItem(NoteTagEntity entity) {
        return new DemoWorkspaceSnapshot.NoteTagItem(noteKey(entity.getNoteId()), tagKey(entity.getTagId()));
    }

    private DemoWorkspaceSnapshot.RevisionItem revisionItem(NoteRevisionEntity entity) {
        return new DemoWorkspaceSnapshot.RevisionItem(
            noteKey(entity.getNoteId()), value(entity.getVersionNo()), entity.getTitle(), entity.getContentMd(),
            entity.getContentPlain(), folderKey(entity.getFolderId()), noteKey(entity.getParentId()),
            value(entity.getSortOrder()), Boolean.TRUE.equals(entity.getPinned()), entity.getCreatedAt());
    }

    private DemoWorkspaceSnapshot.ShareItem shareItem(NoteShareEntity entity) {
        return new DemoWorkspaceSnapshot.ShareItem(
            noteKey(entity.getNoteId()), Boolean.TRUE.equals(entity.getEnabled()), entity.getExpiresAt());
    }

    private DemoWorkspaceSnapshot.ConversationItem conversationItem(AgentConversationEntity entity) {
        return new DemoWorkspaceSnapshot.ConversationItem(
            conversationKey(entity.getId()), entity.getTitle(), entity.getStatus(), entity.getCreatedAt(),
            entity.getUpdatedAt(), entity.getArchivedAt());
    }

    private DemoWorkspaceSnapshot.MessageItem messageItem(AgentMessageEntity entity) {
        return new DemoWorkspaceSnapshot.MessageItem(
            conversationKey(entity.getConversationId()), entity.getRole(), entity.getContent(), entity.getStatus(),
            entity.getToolName(), entity.getMetadataJson(), entity.getCreatedAt(), entity.getUpdatedAt());
    }

    private String folderKey(Long id) {
        return id == null ? null : "folder-" + id;
    }

    private String noteKey(Long id) {
        return id == null ? null : "note-" + id;
    }

    private String tagKey(Long id) {
        return id == null ? null : "tag-" + id;
    }

    private String conversationKey(Long id) {
        return id == null ? null : "conversation-" + id;
    }

    private int value(Integer value) {
        return value == null ? 0 : value;
    }
}
