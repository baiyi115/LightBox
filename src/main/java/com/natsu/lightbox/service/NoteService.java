package com.natsu.lightbox.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.common.ApiResponse;
import com.natsu.lightbox.common.MarkdownUtils;
import com.natsu.lightbox.common.OwnershipGuard;
import com.natsu.lightbox.common.PageResponse;
import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.TreeBuilder;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.dto.CreateNoteRequest;
import com.natsu.lightbox.dto.MoveNoteRequest;
import com.natsu.lightbox.dto.NoteQueryRequest;
import com.natsu.lightbox.dto.UpdateNoteMetaRequest;
import com.natsu.lightbox.dto.UpdateNoteRequest;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.entity.NoteTagEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.mapper.NoteTagMapper;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.service.ai.AiSummaryService;
import com.natsu.lightbox.vo.NoteBacklinkResponse;
import com.natsu.lightbox.vo.NoteDetailResponse;
import com.natsu.lightbox.vo.NoteSummaryResponse;
import com.natsu.lightbox.vo.NoteTreeNodeResponse;
import com.natsu.lightbox.vo.NoteTreeResponse;
import com.natsu.lightbox.vo.NoteVersionResponse;
import com.natsu.lightbox.vo.TagResponse;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
public class NoteService {

    /** Deeper than any real page tree; bounds the recursive parent walk. */
    private static final int MAX_PARENT_DEPTH = 100;

    private static final TypeReference<PageResponse<NoteSummaryResponse>> NOTE_SUMMARY_PAGE_TYPE =
            new TypeReference<>() {};
    /** Sibling positions are spaced out so one move rarely needs a full renumber. */
    private static final int SORT_GAP = 100;

    private static final Pattern COVER_PRESET = Pattern.compile("^[a-z0-9-]{1,32}$");
    private static final Pattern COVER_URL = Pattern.compile("^https?://\\S{1,248}$");

    private final NoteMapper noteMapper;
    private final NoteTagMapper noteTagMapper;
    private final TagService tagService;
    private final NoteRevisionService noteRevisionService;
    private final NoteLinkService noteLinkService;
    private final NoteShareService noteShareService;
    private final NoteCacheService cacheService;
    private final NoteMutationSideEffects mutationSideEffects;
    private final NoteConflictSnapshotReader conflictSnapshotReader;
    private final ImageService imageService;
    private final ObjectMapper objectMapper;

    @org.springframework.beans.factory.annotation.Autowired
    private com.natsu.lightbox.mapper.AgentMessageMapper agentEvidenceMessages;

    public NoteService(
            NoteMapper noteMapper,
            NoteTagMapper noteTagMapper,
            TagService tagService,
            NoteRevisionService noteRevisionService,
            NoteLinkService noteLinkService,
            NoteShareService noteShareService,
            NoteCacheService cacheService,
            NoteMutationSideEffects mutationSideEffects,
            NoteConflictSnapshotReader conflictSnapshotReader,
            ImageService imageService,
            ObjectMapper objectMapper) {
        this.noteMapper = noteMapper;
        this.noteTagMapper = noteTagMapper;
        this.tagService = tagService;
        this.noteRevisionService = noteRevisionService;
        this.noteLinkService = noteLinkService;
        this.noteShareService = noteShareService;
        this.cacheService = cacheService;
        this.mutationSideEffects = mutationSideEffects;
        this.conflictSnapshotReader = conflictSnapshotReader;
        this.imageService = imageService;
        this.objectMapper = objectMapper;
    }

    @Transactional(rollbackFor = Exception.class)
    public Long createNote(CreateNoteRequest request) {
        Long userId = SecurityUtils.getCurrentUserId();
        Long parentId = validateParentNote(request.getParentId(), userId, null);

        NoteEntity noteEntity = new NoteEntity();
        String contentMd = normalizeContent(request.getContentMd());
        noteEntity.setUserId(userId);
        noteEntity.setTitle(request.getTitle().trim());
        noteEntity.setIcon(normalizeIcon(request.getIcon()));
        noteEntity.setCover(normalizeCover(request.getCover()));
        noteEntity.setContentMd(contentMd);
        noteEntity.setContentPlain(MarkdownUtils.toPlainText(contentMd));
        noteEntity.setParentId(parentId);
        noteEntity.setSortOrder(normalizeSortOrder(request.getSortOrder()));
        noteEntity.setPinned(Boolean.TRUE.equals(request.getPinned()));
        noteEntity.setCreatedAt(LocalDateTime.now());
        noteEntity.setUpdatedAt(LocalDateTime.now());
        noteMapper.insert(noteEntity);

        tagService.replaceNoteTags(noteEntity.getId(), userId, request.getTagIds());
        noteLinkService.replaceLinks(noteEntity.getId(), userId, contentMd);
        mutationSideEffects.afterCreate(noteEntity);
        return noteEntity.getId();
    }

    @Transactional(rollbackFor = Exception.class)
    public NoteVersionResponse updateNote(Long noteId, UpdateNoteRequest request) {
        Long userId = SecurityUtils.getCurrentUserId();
        NoteEntity noteEntity = getActiveNoteByUser(noteId, userId);
        Long parentId = validateParentNote(request.getParentId(), userId, noteId);
        Integer sortOrder = normalizeSortOrder(request.getSortOrder());
        String contentMd = normalizeContent(request.getContentMd());
        String title = request.getTitle().trim();
        String contentPlain = MarkdownUtils.toPlainText(contentMd);
        Boolean pinned = noteEntity.getPinned();

        if (!Objects.equals(noteEntity.getVersion(), request.getExpectedVersion())) {
            throw conflict(noteId, "Note has been modified by another operation, please reload and retry");
        }
        if (!hasNoteChanged(noteEntity, title, contentMd, contentPlain, parentId, sortOrder)) {
            return toVersionResponse(noteEntity);
        }

        // The revision snapshot captures the pre-update state, but it must only be
        // written after the optimistic-lock CAS succeeds: inserting it first would
        // let two racing transactions compute the same versionNo and turn the
        // loser's 409 into a duplicate-key 500.
        NoteEntity preUpdateState = NoteRevisionService.copyPreUpdateState(noteEntity);

        noteEntity.setUpdatedAt(LocalDateTime.now());
        noteEntity.setTitle(title);
        noteEntity.setContentMd(contentMd);
        noteEntity.setContentPlain(contentPlain);
        noteEntity.setParentId(parentId);
        noteEntity.setSortOrder(sortOrder);
        int updatedRows = noteMapper.updateById(noteEntity);
        if (updatedRows == 0) {
            throw conflict(noteId, "Note has been modified concurrently, please reload and retry");
        }
        noteLinkService.replaceLinks(noteId, userId, contentMd);
        noteRevisionService.saveSnapshotIfChanged(
                preUpdateState, title, contentMd, contentPlain, parentId, sortOrder, pinned);
        mutationSideEffects.afterContentChange(noteEntity);
        return toVersionResponse(noteEntity);
    }

    /**
     * Moves a page in the tree without touching its content version. Dragging a
     * page is navigation, not an edit: an editor holding the content open must
     * not get a 409 just because the page moved under a different parent.
     */
    @Transactional(rollbackFor = Exception.class)
    public void moveNote(Long noteId, MoveNoteRequest request) {
        Long userId = SecurityUtils.getCurrentUserId();
        NoteEntity noteEntity = getActiveNoteByUser(noteId, userId);
        Long parentId = validateParentNote(request.getParentId(), userId, noteId);

        List<NoteEntity> siblings = noteMapper.selectList(new LambdaQueryWrapper<NoteEntity>()
                .select(NoteEntity::getId, NoteEntity::getParentId, NoteEntity::getSortOrder)
                .eq(NoteEntity::getUserId, userId)
                .isNull(NoteEntity::getDeletedAt)
                .ne(NoteEntity::getId, noteId)
                .eq(request.getParentId() != null, NoteEntity::getParentId, request.getParentId())
                .isNull(request.getParentId() == null, NoteEntity::getParentId)
                .orderByAsc(NoteEntity::getSortOrder, NoteEntity::getId));

        int index = siblings.size();
        Long beforeId = request.getBeforeId();
        if (beforeId != null) {
            int beforeIndex = -1;
            for (int i = 0; i < siblings.size(); i++) {
                if (beforeId.equals(siblings.get(i).getId())) {
                    beforeIndex = i;
                    break;
                }
            }
            if (beforeIndex < 0) {
                throw new BusinessException(ResultCode.BAD_REQUEST, "The page to insert before is not a sibling");
            }
            index = beforeIndex;
        }

        if (alreadyAtPosition(noteEntity, parentId, siblings, index)) {
            return;
        }
        Integer sortOrder = insertionSortOrder(siblings, index);
        if (sortOrder != null) {
            if (Objects.equals(noteEntity.getSortOrder(), sortOrder)
                    && Objects.equals(noteEntity.getParentId(), parentId)) {
                return;
            }
            noteMapper.update(
                    null,
                    new LambdaUpdateWrapper<NoteEntity>()
                            .eq(NoteEntity::getId, noteId)
                            .eq(NoteEntity::getUserId, userId)
                            .isNull(NoteEntity::getDeletedAt)
                            .set(NoteEntity::getParentId, parentId)
                            .set(NoteEntity::getSortOrder, sortOrder));
        } else {
            // No room between neighbors: compact only this sibling group.
            List<NoteEntity> ordered = new ArrayList<>(siblings.size() + 1);
            ordered.addAll(siblings);
            ordered.add(index, noteEntity);
            for (int position = 0; position < ordered.size(); position++) {
                NoteEntity sibling = ordered.get(position);
                int order = position * SORT_GAP;
                boolean moved = sibling.getId().equals(noteId);
                if (!Objects.equals(sibling.getSortOrder(), order)
                        || (moved && !Objects.equals(sibling.getParentId(), parentId))) {
                    noteMapper.update(
                            null,
                            new LambdaUpdateWrapper<NoteEntity>()
                                    .eq(NoteEntity::getId, sibling.getId())
                                    .eq(NoteEntity::getUserId, userId)
                                    .isNull(NoteEntity::getDeletedAt)
                                    .set(moved, NoteEntity::getParentId, parentId)
                                    .set(NoteEntity::getSortOrder, order));
                }
            }
        }
        mutationSideEffects.afterIndexMetadataChange(noteEntity);
    }

    private boolean alreadyAtPosition(NoteEntity note, Long parentId, List<NoteEntity> siblings, int index) {
        return Objects.equals(note.getParentId(), parentId)
                && (index == 0 || comparePosition(siblings.get(index - 1), note) < 0)
                && (index == siblings.size() || comparePosition(note, siblings.get(index)) < 0);
    }

    private int comparePosition(NoteEntity first, NoteEntity second) {
        int order = Comparator.nullsFirst(Integer::compareTo).compare(first.getSortOrder(), second.getSortOrder());
        return order != 0 ? order : first.getId().compareTo(second.getId());
    }

    private Integer insertionSortOrder(List<NoteEntity> siblings, int index) {
        if (siblings.isEmpty()) {
            return 0;
        }
        if (index == 0) {
            int next = normalizeSortOrder(siblings.get(0).getSortOrder());
            return next >= SORT_GAP ? next - SORT_GAP : null;
        }
        int previous = normalizeSortOrder(siblings.get(index - 1).getSortOrder());
        if (index == siblings.size()) {
            return previous <= Integer.MAX_VALUE - SORT_GAP ? previous + SORT_GAP : null;
        }
        int next = normalizeSortOrder(siblings.get(index).getSortOrder());
        return (long) next - previous > 1 ? (int) (previous + ((long) next - previous) / 2) : null;
    }

    private NoteVersionResponse toVersionResponse(NoteEntity noteEntity) {
        return NoteVersionResponse.builder()
                .id(noteEntity.getId())
                .title(noteEntity.getTitle())
                .version(noteEntity.getVersion())
                .updatedAt(noteEntity.getUpdatedAt())
                .build();
    }

    private BusinessException conflict(Long noteId, String message) {
        Long userId = SecurityUtils.getCurrentUserId();
        return new BusinessException(ResultCode.CONFLICT, message, conflictSnapshotReader.read(noteId, userId));
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteNote(Long noteId) {
        Long userId = SecurityUtils.getCurrentUserId();
        NoteEntity noteEntity = getActiveNoteByUser(noteId, userId);
        LocalDateTime now = LocalDateTime.now();
        noteEntity.setDeletedAt(now);
        noteEntity.setUpdatedAt(now);
        if (noteMapper.updateById(noteEntity) == 0) {
            throw conflict(noteId, "Note has been modified concurrently, please reload and retry");
        }
        noteShareService.disableShare(noteId, userId);
        if (agentEvidenceMessages != null) agentEvidenceMessages.deleteEvidenceForNote(userId, noteId);
        mutationSideEffects.afterDelete(noteId, userId);
    }

    @Transactional(rollbackFor = Exception.class)
    public void restoreNote(Long noteId) {
        Long userId = SecurityUtils.getCurrentUserId();
        NoteEntity noteEntity = getNoteByUser(noteId, userId);
        if (noteEntity.getDeletedAt() == null) {
            return;
        }
        boolean detachParent =
                noteEntity.getParentId() != null && findActiveNoteByUser(noteEntity.getParentId(), userId) == null;
        LocalDateTime now = LocalDateTime.now();

        UpdateWrapper<NoteEntity> updateWrapper = new UpdateWrapper<NoteEntity>()
                .eq("id", noteId)
                .eq("user_id", userId)
                .isNotNull("deleted_at")
                .set("deleted_at", null)
                .set("updated_at", now);
        if (detachParent) {
            updateWrapper.set("parent_id", null);
            noteEntity.setParentId(null);
        }
        noteMapper.update(null, updateWrapper);
        noteEntity.setDeletedAt(null);
        noteEntity.setUpdatedAt(now);
        mutationSideEffects.afterContentChange(noteEntity);
    }

    @Transactional(rollbackFor = Exception.class)
    public void purgeNote(Long noteId) {
        Long userId = SecurityUtils.getCurrentUserId();
        NoteEntity noteEntity = getNoteByUser(noteId, userId);
        noteShareService.disableShare(noteId, userId);
        if (agentEvidenceMessages != null) agentEvidenceMessages.deleteEvidenceForNote(userId, noteId);

        // Collect every image embedded in the note and its revisions before the
        // rows disappear; images still referenced elsewhere survive the cleanup.
        java.util.LinkedHashSet<String> imageKeys = new java.util.LinkedHashSet<>();
        imageKeys.addAll(imageService.extractImageObjectKeys(noteEntity.getContentMd()));
        for (String revisionContent : noteRevisionService.findRevisionContents(noteId)) {
            imageKeys.addAll(imageService.extractImageObjectKeys(revisionContent));
        }
        java.util.LinkedHashSet<String> orphanKeys = new java.util.LinkedHashSet<>(imageKeys);
        if (!imageKeys.isEmpty()) {
            // One query for every image of this page instead of one per image.
            for (com.natsu.lightbox.mapper.ImageReferenceCount row :
                    noteMapper.countOtherImageReferencesBatch(userId, noteId, imageKeys)) {
                if (row.getRefCount() > 0) {
                    orphanKeys.remove(row.getObjectKey());
                }
            }
        }

        noteTagMapper.delete(new LambdaQueryWrapper<NoteTagEntity>().eq(NoteTagEntity::getNoteId, noteId));
        noteRevisionService.deleteByNoteId(noteId);
        noteMapper.deleteById(noteId);
        mutationSideEffects.afterDelete(noteId, userId);
        mutationSideEffects.scheduleOrphanImageCleanup(userId, orphanKeys, imageService);
    }

    public NoteDetailResponse getNoteDetail(Long noteId) {
        return getFreshNoteDetail(noteId);
    }

    public PageResponse<NoteSummaryResponse> listNotes(NoteQueryRequest request) {
        Long userId = SecurityUtils.getCurrentUserId();
        return cacheService.getOrLoadNoteList(
                userId, "active", request, NOTE_SUMMARY_PAGE_TYPE, () -> listActiveNotes(userId, request));
    }

    private PageResponse<NoteSummaryResponse> listActiveNotes(Long userId, NoteQueryRequest request) {
        LambdaQueryWrapper<NoteEntity> wrapper = new LambdaQueryWrapper<NoteEntity>()
                .select(
                        NoteEntity::getId,
                        NoteEntity::getTitle,
                        NoteEntity::getIcon,
                        NoteEntity::getParentId,
                        NoteEntity::getSortOrder,
                        NoteEntity::getPinned,
                        NoteEntity::getUpdatedAt,
                        NoteEntity::getDeletedAt)
                .eq(NoteEntity::getUserId, userId)
                .isNull(NoteEntity::getDeletedAt)
                .orderByDesc(NoteEntity::getPinned, NoteEntity::getUpdatedAt, NoteEntity::getId);

        if (request.getPinned() != null) {
            wrapper.eq(NoteEntity::getPinned, request.getPinned());
        }
        if (request.getTagId() != null) {
            wrapper.apply(
                    "EXISTS (SELECT 1 FROM note_tag nt WHERE nt.note_id = id AND nt.tag_id = {0})", request.getTagId());
        }

        Page<NoteEntity> page = noteMapper.selectPage(new Page<>(request.getPageNum(), request.getPageSize()), wrapper);
        List<NoteSummaryResponse> records = toSummaryResponses(page.getRecords());

        return PageResponse.<NoteSummaryResponse>builder()
                .pageNum(page.getCurrent())
                .pageSize(page.getSize())
                .total(page.getTotal())
                .records(records)
                .build();
    }

    public PageResponse<NoteSummaryResponse> listTrash(NoteQueryRequest request) {
        Long userId = SecurityUtils.getCurrentUserId();
        return cacheService.getOrLoadNoteList(
                userId, "trash", request, NOTE_SUMMARY_PAGE_TYPE, () -> listDeletedNotes(userId, request));
    }

    private PageResponse<NoteSummaryResponse> listDeletedNotes(Long userId, NoteQueryRequest request) {
        LambdaQueryWrapper<NoteEntity> wrapper = new LambdaQueryWrapper<NoteEntity>()
                .select(
                        NoteEntity::getId,
                        NoteEntity::getTitle,
                        NoteEntity::getIcon,
                        NoteEntity::getParentId,
                        NoteEntity::getSortOrder,
                        NoteEntity::getPinned,
                        NoteEntity::getUpdatedAt,
                        NoteEntity::getDeletedAt)
                .eq(NoteEntity::getUserId, userId)
                .isNotNull(NoteEntity::getDeletedAt)
                .orderByDesc(NoteEntity::getDeletedAt, NoteEntity::getId);

        Page<NoteEntity> page = noteMapper.selectPage(new Page<>(request.getPageNum(), request.getPageSize()), wrapper);
        return PageResponse.<NoteSummaryResponse>builder()
                .pageNum(page.getCurrent())
                .pageSize(page.getSize())
                .total(page.getTotal())
                .records(toSummaryResponses(page.getRecords()))
                .build();
    }

    /**
     * The sidebar's whole payload as the endpoint's response body, cached in
     * exactly that form: a hit hands the stored JSON straight to the response,
     * so neither the 2000-node tree nor its wrapper is rebuilt. Tags ride along
     * because a tag change already bumps the same version stamp the tree is
     * cached and revalidated under.
     */
    public String getNoteTreeJson() {
        Long userId = SecurityUtils.getCurrentUserId();
        return cacheService.getOrLoadNoteTreeJson(
                userId, () -> serializeTree(new NoteTreeResponse(buildNoteTree(userId), tagService.listTags(userId))));
    }

    private String serializeTree(NoteTreeResponse tree) {
        try {
            return objectMapper.writeValueAsString(ApiResponse.success(tree));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize the page tree", ex);
        }
    }

    /**
     * Stamp that changes whenever anything visible in the tree changes, used as
     * the tree endpoint's ETag. The user id is part of it so a client that
     * switches accounts can never revalidate against another user's tree
     * version. Null means "cannot tell": callers send a full body.
     */
    public String treeVersion() {
        Long userId = SecurityUtils.getCurrentUserId();
        String version = cacheService.currentListVersion(userId);
        return version == null ? null : userId + "-" + version;
    }

    private List<NoteTreeNodeResponse> buildNoteTree(Long userId) {
        List<NoteEntity> notes = noteMapper.selectList(new LambdaQueryWrapper<NoteEntity>()
                .select(
                        NoteEntity::getId,
                        NoteEntity::getTitle,
                        NoteEntity::getIcon,
                        NoteEntity::getParentId,
                        NoteEntity::getSortOrder)
                .eq(NoteEntity::getUserId, userId)
                .isNull(NoteEntity::getDeletedAt)
                .orderByAsc(NoteEntity::getSortOrder, NoteEntity::getId));

        List<NoteTreeNodeResponse> nodes = new ArrayList<>(notes.size());
        for (NoteEntity note : notes) {
            nodes.add(NoteTreeNodeResponse.builder()
                    .id(note.getId())
                    .title(note.getTitle())
                    .icon(note.getIcon())
                    .parentId(note.getParentId())
                    .sortOrder(normalizeSortOrder(note.getSortOrder()))
                    .build());
        }

        return TreeBuilder.build(
                nodes,
                NoteTreeNodeResponse::getId,
                NoteTreeNodeResponse::getParentId,
                NoteTreeNodeResponse::getChildren,
                Comparator.comparing(NoteTreeNodeResponse::getSortOrder).thenComparing(NoteTreeNodeResponse::getId));
    }

    /**
     * Writes display metadata without touching version or updated_at: pinning
     * is not an edit, so it must neither reorder "recently edited" nor turn an
     * open editor's next save into a 409.
     */
    @Transactional(rollbackFor = Exception.class)
    public void updateMeta(Long noteId, UpdateNoteMetaRequest request) {
        Long userId = SecurityUtils.getCurrentUserId();
        NoteEntity noteEntity = getActiveNoteByUser(noteId, userId);
        String icon = normalizeIcon(request.getIcon());
        String cover = normalizeCover(request.getCover());
        boolean pinnedChanged =
                request.getPinned() != null && !request.getPinned().equals(noteEntity.getPinned());
        // A null field means "leave unchanged"; an empty string clears it.
        boolean iconChanged = request.getIcon() != null && !Objects.equals(icon, noteEntity.getIcon());
        boolean coverChanged = request.getCover() != null && !Objects.equals(cover, noteEntity.getCover());
        if (!pinnedChanged && !iconChanged && !coverChanged) {
            return;
        }
        LambdaUpdateWrapper<NoteEntity> update = new LambdaUpdateWrapper<NoteEntity>()
                .eq(NoteEntity::getId, noteId)
                .eq(NoteEntity::getUserId, userId)
                .isNull(NoteEntity::getDeletedAt);
        if (pinnedChanged) {
            update.set(NoteEntity::getPinned, request.getPinned());
        }
        if (iconChanged) {
            update.set(NoteEntity::getIcon, icon);
        }
        if (coverChanged) {
            update.set(NoteEntity::getCover, cover);
        }
        noteMapper.update(null, update);
        if (pinnedChanged) {
            mutationSideEffects.afterIndexMetadataChange(noteEntity);
        }
    }

    private static String normalizeIcon(String icon) {
        if (icon == null) {
            return null;
        }
        String trimmed = icon.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * Covers are either a preset id shared with the frontend or an absolute
     * image URL. Rejecting arbitrary CSS keeps a shared page from injecting
     * background rules into every visitor's browser.
     */
    private static String normalizeCover(String cover) {
        if (cover == null) {
            return null;
        }
        String trimmed = cover.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (!COVER_PRESET.matcher(trimmed).matches()
                && !COVER_URL.matcher(trimmed).matches()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "Unsupported page cover value");
        }
        return trimmed;
    }

    public List<NoteBacklinkResponse> listBacklinks(Long noteId) {
        Long userId = SecurityUtils.getCurrentUserId();
        getActiveNoteByUser(noteId, userId);
        return noteLinkService.listBacklinks(noteId, userId);
    }

    /** A single page as a portable Markdown file, with its metadata as frontmatter. */
    public NoteExport exportMarkdown(Long noteId) {
        Long userId = SecurityUtils.getCurrentUserId();
        NoteEntity note = getActiveNoteByUser(noteId, userId);
        StringBuilder content = new StringBuilder("---\n");
        content.append("title: ").append(yamlQuote(note.getTitle())).append('\n');
        if (StringUtils.hasText(note.getIcon())) {
            content.append("icon: ").append(yamlQuote(note.getIcon())).append('\n');
        }
        List<TagResponse> tags = tagService.listTagsByNoteId(noteId);
        if (!tags.isEmpty()) {
            content.append("tags:\n");
            for (TagResponse tag : tags) {
                content.append("  - ").append(yamlQuote(tag.getName())).append('\n');
            }
        }
        if (note.getCreatedAt() != null) {
            content.append("created: ").append(note.getCreatedAt()).append('\n');
        }
        if (note.getUpdatedAt() != null) {
            content.append("updated: ").append(note.getUpdatedAt()).append('\n');
        }
        content.append("---\n\n");
        String body = note.getContentMd() == null ? "" : note.getContentMd();
        content.append(body);
        if (!body.endsWith("\n")) {
            content.append('\n');
        }
        return new NoteExport(markdownFileName(note.getTitle()), content.toString());
    }

    private static String yamlQuote(String value) {
        String safe = value == null
                ? ""
                : value.replace("\\", "\\\\")
                        .replace("\"", "\\\"")
                        .replace("\r", " ")
                        .replace("\n", " ");
        return "\"" + safe + "\"";
    }

    private static String markdownFileName(String title) {
        String name = title == null
                ? ""
                : title.replaceAll("[\\\\/:*?\"<>|\\r\\n]", "-").trim();
        if (name.isEmpty()) {
            name = "未命名页面";
        }
        if (name.length() > 80) {
            name = name.substring(0, 80).trim();
        }
        return name + ".md";
    }

    public record NoteExport(String fileName, String content) {}

    /**
     * Cache-bypassing detail read for callers that must act on the latest committed
     * state (e.g. Agent-approved updates) and need the live version for the CAS check.
     */
    public NoteDetailResponse getFreshNoteDetail(Long noteId) {
        Long userId = SecurityUtils.getCurrentUserId();
        return toDetailResponse(getActiveNoteByUser(noteId, userId));
    }

    /** Lightweight live access check before an Agent returns a pinned snapshot or cached page. */
    public void requireActiveNoteAccess(Long noteId) {
        Long userId = SecurityUtils.getCurrentUserId();
        NoteEntity note = noteMapper.selectOne(new LambdaQueryWrapper<NoteEntity>()
                .select(NoteEntity::getId)
                .eq(NoteEntity::getId, noteId)
                .eq(NoteEntity::getUserId, userId)
                .isNull(NoteEntity::getDeletedAt));
        if (note == null) throw new BusinessException(ResultCode.NOT_FOUND, "Note does not exist");
    }

    private NoteDetailResponse toDetailResponse(NoteEntity noteEntity) {
        return NoteDetailResponse.builder()
                .id(noteEntity.getId())
                .title(noteEntity.getTitle())
                .icon(noteEntity.getIcon())
                .cover(noteEntity.getCover())
                .contentMd(noteEntity.getContentMd())
                .summary(noteEntity.getSummary())
                .summaryGeneratedAt(noteEntity.getSummaryGeneratedAt())
                .summaryStale(noteEntity.getSummary() != null && !AiSummaryService.isCurrent(noteEntity))
                .parentId(noteEntity.getParentId())
                .sortOrder(normalizeSortOrder(noteEntity.getSortOrder()))
                .pinned(noteEntity.getPinned())
                .version(noteEntity.getVersion())
                .tags(tagService.listTagsByNoteId(noteEntity.getId()))
                .share(noteShareService.findShare(noteEntity.getId(), noteEntity.getUserId()))
                .createdAt(noteEntity.getCreatedAt())
                .updatedAt(noteEntity.getUpdatedAt())
                .deletedAt(noteEntity.getDeletedAt())
                .build();
    }

    private List<NoteSummaryResponse> toSummaryResponses(List<NoteEntity> notes) {
        List<Long> noteIds = notes.stream().map(NoteEntity::getId).toList();
        Map<Long, List<TagResponse>> tagsByNoteId = tagService.listTagsByNoteIds(noteIds);
        return notes.stream()
                .map(note -> NoteSummaryResponse.builder()
                        .id(note.getId())
                        .title(note.getTitle())
                        .icon(note.getIcon())
                        .parentId(note.getParentId())
                        .sortOrder(normalizeSortOrder(note.getSortOrder()))
                        .pinned(note.getPinned())
                        .tags(tagsByNoteId.getOrDefault(note.getId(), List.of()))
                        .updatedAt(note.getUpdatedAt())
                        .deletedAt(note.getDeletedAt())
                        .build())
                .toList();
    }

    private NoteEntity getNoteByUser(Long noteId, Long userId) {
        return OwnershipGuard.getOwned(
                noteMapper,
                NoteEntity::getId,
                noteId,
                NoteEntity::getUserId,
                userId,
                ResultCode.NOT_FOUND,
                "Note does not exist");
    }

    private NoteEntity getActiveNoteByUser(Long noteId, Long userId) {
        NoteEntity noteEntity = findActiveNoteByUser(noteId, userId);
        if (noteEntity == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "Note does not exist");
        }
        return noteEntity;
    }

    private NoteEntity findActiveNoteByUser(Long noteId, Long userId) {
        return noteMapper.selectOne(new LambdaQueryWrapper<NoteEntity>()
                .eq(NoteEntity::getId, noteId)
                .eq(NoteEntity::getUserId, userId)
                .isNull(NoteEntity::getDeletedAt));
    }

    private Long validateParentNote(Long parentId, Long userId, Long currentNoteId) {
        if (parentId == null || parentId <= 0) {
            return null;
        }
        // One recursive query returns the parent and its whole ancestor chain;
        // walking it used to cost one SELECT per level on every save. A cycle
        // shows up as a repeated id within the depth cap.
        List<NoteEntity> chain = noteMapper.selectAncestors(userId, List.of(parentId), MAX_PARENT_DEPTH);
        if (chain.isEmpty()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "Parent note selection is invalid");
        }
        Set<Long> visited = new HashSet<>();
        for (NoteEntity node : chain) {
            if (node.getId().equals(currentNoteId)) {
                throw new BusinessException(ResultCode.BAD_REQUEST, "Parent note cannot be a child of itself");
            }
            if (!visited.add(node.getId())) {
                throw new BusinessException(ResultCode.BAD_REQUEST, "Parent note hierarchy is invalid");
            }
        }
        return parentId;
    }

    private Integer normalizeSortOrder(Integer sortOrder) {
        return sortOrder == null ? 0 : sortOrder;
    }

    private String normalizeContent(String contentMd) {
        return contentMd == null ? "" : contentMd;
    }

    private boolean hasNoteChanged(
            NoteEntity noteEntity,
            String title,
            String contentMd,
            String contentPlain,
            Long parentId,
            Integer sortOrder) {
        return !title.equals(noteEntity.getTitle())
                || !contentMd.equals(noteEntity.getContentMd())
                || !contentPlain.equals(noteEntity.getContentPlain())
                || !Objects.equals(parentId, noteEntity.getParentId())
                || !Objects.equals(sortOrder, noteEntity.getSortOrder());
    }
}
