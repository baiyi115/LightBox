package com.natsu.lightbox.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.entity.NoteLinkEntity;
import com.natsu.lightbox.mapper.NoteLinkMapper;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.vo.NoteBacklinkResponse;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * Resolves the internal links a page body contains into a small edge table.
 * Links are derived data: every save replaces the outgoing edges for that page
 * in the same transaction, so backlinks never lag behind the visible content.
 */
@Service
public class NoteLinkService {

    static final int MAX_LINKS_PER_NOTE = 200;
    private static final int MAX_WIKI_TITLE_LENGTH = 255;
    private static final Pattern PATH_LINK = Pattern.compile("(?<![A-Za-z0-9:/])/notes/(\\d+)");
    private static final Pattern WIKI_LINK = Pattern.compile("\\[\\[([^\\]]+)\\]\\]");
    private static final Pattern FENCED_CODE = Pattern.compile("```.*?```|~~~.*?~~~", Pattern.DOTALL);
    private static final Pattern INLINE_CODE = Pattern.compile("`[^`\\n]*`");
    private static final Pattern NUMERIC_TITLE = Pattern.compile("\\d+");

    private final NoteLinkMapper noteLinkMapper;
    private final NoteMapper noteMapper;

    public NoteLinkService(NoteLinkMapper noteLinkMapper, NoteMapper noteMapper) {
        this.noteLinkMapper = noteLinkMapper;
        this.noteMapper = noteMapper;
    }

    @Transactional(rollbackFor = Exception.class)
    public void replaceLinks(Long sourceId, Long userId, String contentMd) {
        noteLinkMapper.delete(new LambdaQueryWrapper<NoteLinkEntity>()
                .eq(NoteLinkEntity::getSourceId, sourceId)
                .eq(NoteLinkEntity::getUserId, userId));
        writeLinks(sourceId, userId, contentMd);
    }

    public List<NoteBacklinkResponse> listBacklinks(Long noteId, Long userId) {
        return noteLinkMapper.findBacklinks(userId, noteId);
    }

    /**
     * Rebuilds every edge for one workspace. Demo cloning and archive import
     * insert pages in bulk, bypassing the save path that normally resolves links.
     */
    @Transactional(rollbackFor = Exception.class)
    public void rebuildForUser(Long userId) {
        List<NoteEntity> notes = noteMapper.selectList(new LambdaQueryWrapper<NoteEntity>()
                .select(NoteEntity::getId, NoteEntity::getContentMd)
                .eq(NoteEntity::getUserId, userId)
                .isNull(NoteEntity::getDeletedAt));
        noteLinkMapper.delete(new LambdaQueryWrapper<NoteLinkEntity>().eq(NoteLinkEntity::getUserId, userId));
        for (NoteEntity note : notes) {
            writeLinks(note.getId(), userId, note.getContentMd());
        }
    }

    private void writeLinks(Long sourceId, Long userId, String contentMd) {
        Set<Long> targets = resolveTargetIds(userId, contentMd);
        targets.remove(sourceId);
        LocalDateTime now = LocalDateTime.now();
        int written = 0;
        for (Long targetId : targets) {
            if (written++ >= MAX_LINKS_PER_NOTE) {
                break;
            }
            NoteLinkEntity link = new NoteLinkEntity();
            link.setUserId(userId);
            link.setSourceId(sourceId);
            link.setTargetId(targetId);
            link.setCreatedAt(now);
            noteLinkMapper.insert(link);
        }
    }

    private Set<Long> resolveTargetIds(Long userId, String contentMd) {
        Set<Long> ids = new LinkedHashSet<>();
        Set<String> titles = new LinkedHashSet<>();
        if (!StringUtils.hasText(contentMd)) {
            return ids;
        }
        String text = stripCode(contentMd);
        Matcher pathMatcher = PATH_LINK.matcher(text);
        while (pathMatcher.find() && ids.size() < MAX_LINKS_PER_NOTE) {
            ids.add(Long.valueOf(pathMatcher.group(1)));
        }
        Matcher wikiMatcher = WIKI_LINK.matcher(text);
        while (wikiMatcher.find() && titles.size() < MAX_LINKS_PER_NOTE) {
            String raw = wikiMatcher.group(1);
            String title = raw.split("\\|", 2)[0].split("#", 2)[0].trim();
            if (!title.isEmpty() && title.length() <= MAX_WIKI_TITLE_LENGTH) {
                titles.add(title);
            }
        }
        Set<Long> resolved = new LinkedHashSet<>();
        resolved.addAll(existingIds(userId, ids));
        resolved.addAll(numericTitles(userId, titles));
        resolved.addAll(idsByTitle(userId, titles));
        return resolved;
    }

    private List<Long> existingIds(Long userId, Set<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return noteMapper
                .selectList(new LambdaQueryWrapper<NoteEntity>()
                        .select(NoteEntity::getId)
                        .eq(NoteEntity::getUserId, userId)
                        .isNull(NoteEntity::getDeletedAt)
                        .in(NoteEntity::getId, ids))
                .stream()
                .map(NoteEntity::getId)
                .toList();
    }

    private List<Long> numericTitles(Long userId, Set<String> titles) {
        Set<Long> numeric = titles.stream()
                .filter(title ->
                        title.length() <= 18 && NUMERIC_TITLE.matcher(title).matches())
                .map(Long::valueOf)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (numeric.isEmpty()) {
            return List.of();
        }
        return existingIds(userId, numeric);
    }

    /**
     * Titles are not unique, so the most recently updated page wins. The query
     * is scoped to the same owner and excludes trashed pages.
     */
    private List<Long> idsByTitle(Long userId, Set<String> titles) {
        if (titles.isEmpty()) {
            return List.of();
        }
        List<NoteEntity> notes = noteMapper.selectList(new LambdaQueryWrapper<NoteEntity>()
                .select(NoteEntity::getId, NoteEntity::getTitle, NoteEntity::getUpdatedAt)
                .eq(NoteEntity::getUserId, userId)
                .isNull(NoteEntity::getDeletedAt)
                .in(NoteEntity::getTitle, titles)
                .orderByDesc(NoteEntity::getUpdatedAt)
                .orderByDesc(NoteEntity::getId));
        Map<String, Long> firstByTitle = new java.util.LinkedHashMap<>();
        for (NoteEntity note : notes) {
            firstByTitle.putIfAbsent(note.getTitle(), note.getId());
        }
        return new ArrayList<>(firstByTitle.values());
    }

    /** Code samples must not create real backlinks. */
    static String stripCode(String contentMd) {
        String withoutFences = FENCED_CODE.matcher(contentMd).replaceAll(" ");
        return INLINE_CODE.matcher(withoutFences).replaceAll(" ");
    }
}
