package com.natsu.lightbox.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.natsu.lightbox.common.OwnershipGuard;
import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.dto.BindNoteTagsRequest;
import com.natsu.lightbox.dto.CreateTagRequest;
import com.natsu.lightbox.dto.UpdateTagRequest;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.entity.NoteTagEntity;
import com.natsu.lightbox.entity.TagEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.mapper.NoteTagMapper;
import com.natsu.lightbox.mapper.TagMapper;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.vo.TagResponse;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TagService {

    private final TagMapper tagMapper;
    private final NoteMapper noteMapper;
    private final NoteTagMapper noteTagMapper;
    private final NoteCacheService cacheService;

    public TagService(
            TagMapper tagMapper, NoteMapper noteMapper, NoteTagMapper noteTagMapper, NoteCacheService cacheService) {
        this.tagMapper = tagMapper;
        this.noteMapper = noteMapper;
        this.noteTagMapper = noteTagMapper;
        this.cacheService = cacheService;
    }

    @Transactional(rollbackFor = Exception.class)
    public Long createTag(CreateTagRequest request) {
        Long userId = SecurityUtils.getCurrentUserId();
        checkTagNameUnique(userId, request.getName().trim(), null);

        TagEntity tagEntity = new TagEntity();
        tagEntity.setUserId(userId);
        tagEntity.setName(request.getName().trim());
        tagEntity.setColor(request.getColor());
        // uk_tag_user_name is the authoritative guard; a concurrent duplicate
        // surfaces as a duplicate-key error and must read as a 409, not a 500.
        try {
            tagMapper.insert(tagEntity);
        } catch (org.springframework.dao.DuplicateKeyException ex) {
            throw new BusinessException(ResultCode.CONFLICT, "Tag name already exists");
        }
        // The page-tree payload carries the tag list, so its ETag has to change
        // for a new tag to reach a client that revalidates.
        cacheService.evictNoteLists(userId);
        return tagEntity.getId();
    }

    @Transactional(rollbackFor = Exception.class)
    public void updateTag(Long tagId, UpdateTagRequest request) {
        Long userId = SecurityUtils.getCurrentUserId();
        TagEntity tagEntity = getTagByUser(tagId, userId);
        checkTagNameUnique(userId, request.getName().trim(), tagId);
        tagEntity.setName(request.getName().trim());
        tagEntity.setColor(request.getColor());
        try {
            tagMapper.updateById(tagEntity);
        } catch (org.springframework.dao.DuplicateKeyException ex) {
            throw new BusinessException(ResultCode.CONFLICT, "Tag name already exists");
        }
        cacheService.evictNoteLists(userId);
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteTag(Long tagId) {
        Long userId = SecurityUtils.getCurrentUserId();
        getTagByUser(tagId, userId);
        noteTagMapper.delete(new LambdaQueryWrapper<NoteTagEntity>().eq(NoteTagEntity::getTagId, tagId));
        tagMapper.deleteById(tagId);
        cacheService.evictNoteLists(userId);
    }

    @Transactional(rollbackFor = Exception.class)
    public int deleteTags(List<Long> tagIds) {
        Long userId = SecurityUtils.getCurrentUserId();
        Set<Long> normalizedTagIds = normalizeTagIds(tagIds);
        if (normalizedTagIds.isEmpty()) {
            return 0;
        }

        List<TagEntity> tags = tagMapper.selectBatchIds(normalizedTagIds);
        if (tags.size() != normalizedTagIds.size() || tags.stream().anyMatch(tag -> !userId.equals(tag.getUserId()))) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "Tag selection is invalid");
        }

        noteTagMapper.delete(new LambdaQueryWrapper<NoteTagEntity>().in(NoteTagEntity::getTagId, normalizedTagIds));
        tagMapper.delete(new LambdaQueryWrapper<TagEntity>()
                .eq(TagEntity::getUserId, userId)
                .in(TagEntity::getId, normalizedTagIds));
        cacheService.evictNoteLists(userId);
        return normalizedTagIds.size();
    }

    @Transactional(rollbackFor = Exception.class)
    public int deleteUnusedTags() {
        Long userId = SecurityUtils.getCurrentUserId();
        List<TagEntity> tags =
                tagMapper.selectList(new LambdaQueryWrapper<TagEntity>().eq(TagEntity::getUserId, userId));
        if (tags.isEmpty()) {
            return 0;
        }

        Set<Long> tagIds = tags.stream().map(TagEntity::getId).collect(Collectors.toCollection(LinkedHashSet::new));
        Set<Long> usedTagIds =
                noteTagMapper
                        .selectList(new LambdaQueryWrapper<NoteTagEntity>().in(NoteTagEntity::getTagId, tagIds))
                        .stream()
                        .map(NoteTagEntity::getTagId)
                        .collect(Collectors.toSet());
        Set<Long> unusedTagIds = tagIds.stream()
                .filter(tagId -> !usedTagIds.contains(tagId))
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (unusedTagIds.isEmpty()) {
            return 0;
        }

        tagMapper.delete(new LambdaQueryWrapper<TagEntity>()
                .eq(TagEntity::getUserId, userId)
                .in(TagEntity::getId, unusedTagIds));
        cacheService.evictNoteLists(userId);
        return unusedTagIds.size();
    }

    public List<TagResponse> listTags() {
        return listTags(SecurityUtils.getCurrentUserId());
    }

    /** Also read by the page-tree payload, which serves tags in the same request. */
    public List<TagResponse> listTags(Long userId) {
        return tagMapper
                .selectList(new LambdaQueryWrapper<TagEntity>()
                        .eq(TagEntity::getUserId, userId)
                        .orderByAsc(TagEntity::getName, TagEntity::getId))
                .stream()
                .map(this::toTagResponse)
                .toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public void bindTags(Long noteId, BindNoteTagsRequest request) {
        Long userId = SecurityUtils.getCurrentUserId();
        getNoteByUser(noteId, userId);
        replaceNoteTags(noteId, userId, request.getTagIds());
        cacheService.evictNoteLists(userId);
    }

    @Transactional(rollbackFor = Exception.class)
    public void unbindTag(Long noteId, Long tagId) {
        Long userId = SecurityUtils.getCurrentUserId();
        getNoteByUser(noteId, userId);
        getTagByUser(tagId, userId);
        noteTagMapper.delete(new LambdaQueryWrapper<NoteTagEntity>()
                .eq(NoteTagEntity::getNoteId, noteId)
                .eq(NoteTagEntity::getTagId, tagId));
        cacheService.evictNoteLists(userId);
    }

    public List<TagResponse> listTagsByNoteId(Long noteId) {
        List<Long> tagIds =
                noteTagMapper
                        .selectList(new LambdaQueryWrapper<NoteTagEntity>().eq(NoteTagEntity::getNoteId, noteId))
                        .stream()
                        .map(NoteTagEntity::getTagId)
                        .toList();
        if (tagIds.isEmpty()) {
            return List.of();
        }
        return tagMapper.selectBatchIds(tagIds).stream()
                .map(this::toTagResponse)
                .toList();
    }

    public Map<Long, List<TagResponse>> listTagsByNoteIds(Collection<Long> noteIds) {
        if (noteIds == null || noteIds.isEmpty()) {
            return Map.of();
        }

        List<NoteTagEntity> links =
                noteTagMapper.selectList(new LambdaQueryWrapper<NoteTagEntity>().in(NoteTagEntity::getNoteId, noteIds));
        if (links.isEmpty()) {
            return Map.of();
        }

        Set<Long> tagIds = links.stream().map(NoteTagEntity::getTagId).collect(Collectors.toSet());
        Map<Long, TagResponse> tagById = tagMapper.selectBatchIds(tagIds).stream()
                .collect(Collectors.toMap(TagEntity::getId, this::toTagResponse));

        Map<Long, List<TagResponse>> result = new LinkedHashMap<>();
        for (NoteTagEntity link : links) {
            TagResponse tag = tagById.get(link.getTagId());
            if (tag != null) {
                result.computeIfAbsent(link.getNoteId(), key -> new ArrayList<>())
                        .add(tag);
            }
        }
        return result;
    }

    public void replaceNoteTags(Long noteId, Long userId, List<Long> tagIds) {
        replaceNoteTags(noteId, userId, normalizeTagIds(tagIds), null);
    }

    public void replaceNoteTags(Long noteId, Long userId, Set<Long> targetTagIds, Set<Long> currentTagIds) {
        Set<Long> normalizedTarget = targetTagIds == null ? Set.of() : targetTagIds;
        Set<Long> existingTagIds = currentTagIds == null ? getNoteTagIds(noteId) : currentTagIds;
        if (existingTagIds.equals(normalizedTarget)) {
            return;
        }

        if (normalizedTarget.isEmpty()) {
            noteTagMapper.delete(new LambdaQueryWrapper<NoteTagEntity>().eq(NoteTagEntity::getNoteId, noteId));
            return;
        }

        List<TagEntity> tags = tagMapper.selectBatchIds(normalizedTarget);
        if (tags.size() != normalizedTarget.size() || tags.stream().anyMatch(tag -> !userId.equals(tag.getUserId()))) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "Tag selection is invalid");
        }

        noteTagMapper.delete(new LambdaQueryWrapper<NoteTagEntity>().eq(NoteTagEntity::getNoteId, noteId));
        for (Long tagId : normalizedTarget) {
            NoteTagEntity noteTagEntity = new NoteTagEntity();
            noteTagEntity.setNoteId(noteId);
            noteTagEntity.setTagId(tagId);
            noteTagMapper.insert(noteTagEntity);
        }
    }

    public Set<Long> getNoteTagIds(Long noteId) {
        return noteTagMapper
                .selectList(new LambdaQueryWrapper<NoteTagEntity>().eq(NoteTagEntity::getNoteId, noteId))
                .stream()
                .map(NoteTagEntity::getTagId)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    public Set<Long> normalizeTagIds(List<Long> tagIds) {
        if (tagIds == null || tagIds.isEmpty()) {
            return Set.of();
        }
        return tagIds.stream()
                .filter(tagId -> tagId != null && tagId > 0)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    @Transactional(rollbackFor = Exception.class)
    public void applyRecommendedTagsForVersion(NoteEntity source, List<String> tagNames) {
        NoteEntity current = noteMapper.lockForAiTags(source.getId());
        if (current == null
                || current.getDeletedAt() != null
                || !source.getUserId().equals(current.getUserId())
                || !java.util.Objects.equals(source.getVersion(), current.getVersion())) {
            throw new com.natsu.lightbox.service.async.TaskSkippedException("Tag source changed during generation");
        }
        applyRecommendedTags(source.getId(), source.getUserId(), tagNames);
    }

    @Transactional(rollbackFor = Exception.class)
    public void applyRecommendedTags(Long noteId, Long userId, List<String> tagNames) {
        getNoteByUser(noteId, userId);
        if (tagNames == null || tagNames.isEmpty()) {
            return;
        }

        Set<String> uniqueNames = tagNames.stream()
                .filter(name -> name != null && !name.isBlank())
                .map(String::trim)
                .limit(5)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (uniqueNames.isEmpty()) {
            return;
        }

        List<TagEntity> existingTags = tagMapper.selectList(new LambdaQueryWrapper<TagEntity>()
                .eq(TagEntity::getUserId, userId)
                .in(TagEntity::getName, uniqueNames));

        Set<String> existingNames =
                existingTags.stream().map(TagEntity::getName).collect(Collectors.toSet());

        for (String tagName : uniqueNames) {
            if (existingNames.contains(tagName)) {
                continue;
            }
            TagEntity tagEntity = new TagEntity();
            tagEntity.setUserId(userId);
            tagEntity.setName(tagName);
            tagEntity.setColor(null);
            tagMapper.insert(tagEntity);
            existingTags.add(tagEntity);
        }

        Set<Long> currentTagIds = getNoteTagIds(noteId);
        Set<Long> targetTagIds = new LinkedHashSet<>(currentTagIds);
        for (TagEntity tag : existingTags) {
            targetTagIds.add(tag.getId());
        }
        replaceNoteTags(noteId, userId, targetTagIds, currentTagIds);
        if (!targetTagIds.equals(currentTagIds)) {
            cacheService.evictNoteLists(userId);
        }
    }

    private void checkTagNameUnique(Long userId, String name, Long excludeTagId) {
        LambdaQueryWrapper<TagEntity> wrapper = new LambdaQueryWrapper<TagEntity>()
                .eq(TagEntity::getUserId, userId)
                .eq(TagEntity::getName, name);
        if (excludeTagId != null) {
            wrapper.ne(TagEntity::getId, excludeTagId);
        }
        if (tagMapper.selectCount(wrapper) > 0) {
            throw new BusinessException(ResultCode.CONFLICT, "Tag name already exists");
        }
    }

    private TagEntity getTagByUser(Long tagId, Long userId) {
        return OwnershipGuard.getOwned(
                tagMapper,
                TagEntity::getId,
                tagId,
                TagEntity::getUserId,
                userId,
                ResultCode.NOT_FOUND,
                "Tag does not exist");
    }

    private NoteEntity getNoteByUser(Long noteId, Long userId) {
        NoteEntity noteEntity = noteMapper.selectOne(new LambdaQueryWrapper<NoteEntity>()
                .eq(NoteEntity::getId, noteId)
                .eq(NoteEntity::getUserId, userId)
                .isNull(NoteEntity::getDeletedAt));
        if (noteEntity == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "Note does not exist");
        }
        return noteEntity;
    }

    private TagResponse toTagResponse(TagEntity tagEntity) {
        return TagResponse.builder()
                .id(tagEntity.getId())
                .name(tagEntity.getName())
                .color(tagEntity.getColor())
                .build();
    }
}
