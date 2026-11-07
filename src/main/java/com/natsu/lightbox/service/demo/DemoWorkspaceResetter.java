package com.natsu.lightbox.service.demo;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Puts a demo workspace back to its release snapshot by difference: pages a
 * visitor changed are rewritten, pages they created are removed, and everything
 * else is left alone. Cloning two thousand pages took about two minutes on the
 * current server; restoring the handful a visitor touched keeps a recycled
 * workspace ready before the next visit.
 */
@Component
public class DemoWorkspaceResetter {

    private static final int BATCH_SIZE = 200;

    private final NoteMapper noteMapper;
    private final TagMapper tagMapper;
    private final NoteTagMapper noteTagMapper;
    private final NoteRevisionMapper noteRevisionMapper;
    private final NoteShareMapper noteShareMapper;
    private final AgentConversationMapper conversationMapper;
    private final AgentMessageMapper messageMapper;
    private final DemoReferenceRewriter referenceRewriter;
    private final NoteLinkService noteLinkService;
    private final DemoResources resources;

    public DemoWorkspaceResetter(
            NoteMapper noteMapper,
            TagMapper tagMapper,
            NoteTagMapper noteTagMapper,
            NoteRevisionMapper noteRevisionMapper,
            NoteShareMapper noteShareMapper,
            AgentConversationMapper conversationMapper,
            AgentMessageMapper messageMapper,
            DemoReferenceRewriter referenceRewriter,
            NoteLinkService noteLinkService,
            DemoResources resources) {
        this.noteMapper = noteMapper;
        this.tagMapper = tagMapper;
        this.noteTagMapper = noteTagMapper;
        this.noteRevisionMapper = noteRevisionMapper;
        this.noteShareMapper = noteShareMapper;
        this.conversationMapper = conversationMapper;
        this.messageMapper = messageMapper;
        this.referenceRewriter = referenceRewriter;
        this.noteLinkService = noteLinkService;
        this.resources = resources;
    }

    /**
     * @param preparedAt when the workspace was cloned; later revisions are visitor edits.
     * @return the number of pages that were rewritten, re-created or removed.
     */
    @Transactional(rollbackFor = Exception.class)
    public int restore(
            Long userId, DemoWorkspaceSnapshot snapshot, DemoWorkspaceBaseline baseline, LocalDateTime preparedAt) {
        Objects.requireNonNull(preparedAt, "preparedAt");
        snapshot = resources.applyReplacements(snapshot, baseline.imageReplacements());
        Map<String, Long> pageIds = baseline.noteIds();
        Map<Long, ExpectedPage> expected = expectedPages(snapshot, pageIds, userId);
        if (expected.isEmpty()) {
            throw new IllegalStateException("Demo baseline has no pages");
        }

        // The workspace holds thousands of LONGTEXT pages and the JVM heap is
        // small, so ids are read first and page bodies are compared in batches.
        List<NoteEntity> storedIds = noteMapper.selectList(new LambdaQueryWrapper<NoteEntity>()
                .select(NoteEntity::getId)
                .eq(NoteEntity::getUserId, userId));
        Set<Long> present = new HashSet<>(storedIds.size() * 2);
        int touched = 0;
        for (NoteEntity note : storedIds) {
            if (!expected.containsKey(note.getId())) {
                noteMapper.deleteById(note.getId());
                touched++;
            } else {
                present.add(note.getId());
            }
        }

        Set<Long> rewritten = new LinkedHashSet<>();
        List<Long> existing = new ArrayList<>(present);
        for (int from = 0; from < existing.size(); from += BATCH_SIZE) {
            List<Long> chunk = existing.subList(from, Math.min(from + BATCH_SIZE, existing.size()));
            for (NoteEntity current : noteMapper.selectList(
                    new LambdaQueryWrapper<NoteEntity>().in(NoteEntity::getId, chunk))) {
                ExpectedPage page = expected.get(current.getId());
                if (page != null && differs(current, page)) {
                    noteMapper.restoreFromBaseline(toEntity(userId, page));
                    rewritten.add(page.id());
                    touched++;
                }
            }
        }
        for (ExpectedPage page : expected.values()) {
            if (!present.contains(page.id())) {
                noteMapper.insertWithId(toEntity(userId, page));
                rewritten.add(page.id());
                touched++;
            }
        }

        replaceTags(userId, snapshot, baseline, pageIds);
        replaceShares(userId, snapshot, pageIds);
        replaceConversations(userId, snapshot, pageIds);
        dropVisitorRevisions(userId, preparedAt);
        for (Long noteId : rewritten) {
            noteLinkService.replaceLinks(noteId, userId, expected.get(noteId).contentMd());
        }

        long active = noteMapper.selectCount(new LambdaQueryWrapper<NoteEntity>()
                .eq(NoteEntity::getUserId, userId)
                .isNull(NoteEntity::getDeletedAt));
        if (active != expected.size()) {
            throw new IllegalStateException(
                    "Demo workspace restore left " + active + " pages, expected " + expected.size());
        }
        return touched;
    }

    private Map<Long, ExpectedPage> expectedPages(
            DemoWorkspaceSnapshot snapshot, Map<String, Long> pageIds, Long userId) {
        Map<Long, ExpectedPage> pages = new LinkedHashMap<>();
        for (DemoWorkspaceSnapshot.FolderItem folder : snapshot.folders()) {
            Long id = requirePageId(pageIds, folder.key());
            pages.put(
                    id,
                    new ExpectedPage(
                            id,
                            folder.name(),
                            "",
                            "",
                            pageId(pageIds, folder.parentKey()),
                            folder.sortOrder(),
                            false,
                            null,
                            null,
                            null,
                            null,
                            null));
        }
        for (DemoWorkspaceSnapshot.NoteItem note : snapshot.notes()) {
            Long id = requirePageId(pageIds, note.key());
            Long parentId = pageId(pageIds, note.parentKey());
            if (parentId == null) {
                parentId = pageId(pageIds, note.folderKey());
            }
            String contentMd = referenceRewriter.rewriteMarkdown(note.contentMd(), pageIds, userId);
            String contentPlain = Objects.equals(contentMd, note.contentMd())
                    ? note.contentPlain()
                    : MarkdownUtils.toPlainText(contentMd);
            pages.put(
                    id,
                    new ExpectedPage(
                            id,
                            note.title(),
                            contentMd,
                            contentPlain,
                            parentId,
                            note.sortOrder(),
                            note.pinned(),
                            note.summary(),
                            note.icon(),
                            note.cover(),
                            note.createdAt(),
                            note.updatedAt()));
        }
        return pages;
    }

    private Long requirePageId(Map<String, Long> pageIds, String key) {
        Long id = pageId(pageIds, key);
        if (id == null) {
            throw new IllegalStateException("Demo baseline is missing page " + key);
        }
        return id;
    }

    /** A top-level page has no parent key; immutable maps reject a null lookup. */
    private Long pageId(Map<String, Long> pageIds, String key) {
        return key == null ? null : pageIds.get(key);
    }

    private boolean differs(NoteEntity current, ExpectedPage page) {
        return !Objects.equals(current.getTitle(), page.title())
                || !Objects.equals(current.getContentMd(), page.contentMd())
                || !Objects.equals(current.getContentPlain(), page.contentPlain())
                || !Objects.equals(current.getParentId(), page.parentId())
                || !Objects.equals(current.getSortOrder(), page.sortOrder())
                || Boolean.TRUE.equals(current.getPinned()) != page.pinned()
                || !Objects.equals(current.getIcon(), page.icon())
                || !Objects.equals(current.getCover(), page.cover())
                || !Objects.equals(current.getSummary(), page.summary())
                || current.getDeletedAt() != null
                || (page.updatedAt() != null && !sameSecond(current.getUpdatedAt(), page.updatedAt()));
    }

    private boolean sameSecond(LocalDateTime left, LocalDateTime right) {
        if (left == null || right == null) {
            return left == right;
        }
        return left.withNano(0).equals(right.withNano(0));
    }

    private NoteEntity toEntity(Long userId, ExpectedPage page) {
        NoteEntity entity = new NoteEntity();
        entity.setId(page.id());
        entity.setUserId(userId);
        entity.setTitle(page.title());
        entity.setContentMd(page.contentMd());
        entity.setContentPlain(page.contentPlain());
        entity.setParentId(page.parentId());
        entity.setSortOrder(page.sortOrder());
        entity.setPinned(page.pinned());
        entity.setSummary(page.summary());
        entity.setIcon(page.icon());
        entity.setCover(page.cover());
        entity.setUpdatedAt(page.updatedAt() == null ? LocalDateTime.now() : page.updatedAt());
        entity.setCreatedAt(page.createdAt() == null ? entity.getUpdatedAt() : page.createdAt());
        return entity;
    }

    private void replaceTags(
            Long userId, DemoWorkspaceSnapshot snapshot, DemoWorkspaceBaseline baseline, Map<String, Long> pageIds) {
        // note_tag carries no owner column, so clear it through the page owner.
        noteTagMapper.deleteByNoteOwner(userId);
        tagMapper.delete(new LambdaQueryWrapper<TagEntity>().eq(TagEntity::getUserId, userId));
        for (DemoWorkspaceSnapshot.TagItem tag : snapshot.tags()) {
            Long tagId = tag.key() == null ? null : baseline.tagIds().get(tag.key());
            if (tagId == null) {
                throw new IllegalStateException("Demo baseline is missing tag " + tag.key());
            }
            tagMapper.insertWithId(tagId, userId, tag.name(), tag.color());
        }
        for (DemoWorkspaceSnapshot.NoteTagItem item : snapshot.noteTags()) {
            Long noteId = pageId(pageIds, item.noteKey());
            Long tagId = item.tagKey() == null ? null : baseline.tagIds().get(item.tagKey());
            if (noteId == null || tagId == null) {
                continue;
            }
            NoteTagEntity link = new NoteTagEntity();
            link.setNoteId(noteId);
            link.setTagId(tagId);
            noteTagMapper.insert(link);
        }
    }

    private void replaceShares(Long userId, DemoWorkspaceSnapshot snapshot, Map<String, Long> pageIds) {
        noteShareMapper.delete(new LambdaQueryWrapper<NoteShareEntity>().eq(NoteShareEntity::getUserId, userId));
        LocalDateTime now = LocalDateTime.now();
        for (DemoWorkspaceSnapshot.ShareItem item : snapshot.shares()) {
            Long noteId = pageId(pageIds, item.noteKey());
            if (noteId == null) {
                continue;
            }
            NoteShareEntity share = new NoteShareEntity();
            share.setNoteId(noteId);
            share.setUserId(userId);
            // A new token means a link handed out in a previous visit stops working.
            share.setToken(UUID.randomUUID().toString().replace("-", ""));
            share.setEnabled(item.enabled());
            share.setExpiresAt(item.expiresAt());
            share.setCreatedAt(now);
            share.setUpdatedAt(now);
            noteShareMapper.insert(share);
        }
    }

    private void replaceConversations(Long userId, DemoWorkspaceSnapshot snapshot, Map<String, Long> pageIds) {
        // agent_message cascades from agent_conversation.
        conversationMapper.delete(
                new LambdaQueryWrapper<AgentConversationEntity>().eq(AgentConversationEntity::getUserId, userId));
        Map<String, Long> conversationIds = new LinkedHashMap<>();
        for (DemoWorkspaceSnapshot.ConversationItem item : snapshot.conversations()) {
            AgentConversationEntity conversation = new AgentConversationEntity();
            conversation.setUserId(userId);
            conversation.setTitle(item.title());
            conversation.setStatus(item.status());
            conversation.setCreatedAt(item.createdAt());
            conversation.setUpdatedAt(item.updatedAt());
            conversation.setArchivedAt(item.archivedAt());
            conversationMapper.insert(conversation);
            conversationIds.put(item.key(), conversation.getId());
        }
        for (DemoWorkspaceSnapshot.MessageItem item : snapshot.messages()) {
            Long conversationId = conversationIds.get(item.conversationKey());
            if (conversationId == null) {
                continue;
            }
            AgentMessageEntity message = new AgentMessageEntity();
            message.setConversationId(conversationId);
            message.setRole(item.role());
            message.setContent(referenceRewriter.rewriteMarkdown(item.content(), pageIds, userId));
            message.setStatus(item.status());
            message.setToolName(item.toolName());
            message.setMetadataJson(referenceRewriter.rewriteMetadata(item.metadataJson(), pageIds));
            message.setCreatedAt(item.createdAt());
            message.setUpdatedAt(item.updatedAt());
            messageMapper.insert(message);
        }
    }

    /**
     * Revisions are append-only snapshots of earlier edits. The ones cloned from
     * the release are older than the workspace, so anything newer came from a
     * visitor and must not be readable by the next one.
     */
    private void dropVisitorRevisions(Long userId, LocalDateTime preparedAt) {
        noteRevisionMapper.delete(new LambdaQueryWrapper<NoteRevisionEntity>()
                .eq(NoteRevisionEntity::getUserId, userId)
                .ge(NoteRevisionEntity::getCreatedAt, preparedAt));
    }

    private record ExpectedPage(
            Long id,
            String title,
            String contentMd,
            String contentPlain,
            Long parentId,
            int sortOrder,
            boolean pinned,
            String summary,
            String icon,
            String cover,
            LocalDateTime createdAt,
            LocalDateTime updatedAt) {}
}
