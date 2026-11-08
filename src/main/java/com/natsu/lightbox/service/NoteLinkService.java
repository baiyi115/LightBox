package com.natsu.lightbox.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.entity.NoteLinkEntity;
import com.natsu.lightbox.mapper.NoteLinkMapper;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.vo.NoteBacklinkResponse;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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
    private static final int LINK_INSERT_BATCH = 500;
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
        insertLinks(buildLinks(sourceId, userId, resolveTargetIds(userId, contentMd)));
    }

    public List<NoteBacklinkResponse> listBacklinks(Long noteId, Long userId) {
        return noteLinkMapper.findBacklinks(userId, noteId);
    }

    /**
     * Rebuilds every edge for one workspace. Demo cloning and archive import
     * insert pages in bulk, bypassing the save path that normally resolves links.
     *
     * <p>The title and id index is loaded once: resolving it per page turned a
     * two-thousand-page demo clone into thousands of queries and dominated the
     * clone time.
     */
    @Transactional(rollbackFor = Exception.class)
    public void rebuildForUser(Long userId) {
        List<NoteEntity> notes = noteMapper.selectList(new LambdaQueryWrapper<NoteEntity>()
                .select(
                        NoteEntity::getId,
                        NoteEntity::getTitle,
                        NoteEntity::getContentMd,
                        NoteEntity::getUpdatedAt)
                .eq(NoteEntity::getUserId, userId)
                .isNull(NoteEntity::getDeletedAt)
                .orderByDesc(NoteEntity::getUpdatedAt)
                .orderByDesc(NoteEntity::getId));
        Set<Long> activeIds = new LinkedHashSet<>();
        Map<String, Long> idByTitle = new LinkedHashMap<>();
        for (NoteEntity note : notes) {
            activeIds.add(note.getId());
            idByTitle.putIfAbsent(note.getTitle(), note.getId());
        }
        noteLinkMapper.delete(new LambdaQueryWrapper<NoteLinkEntity>().eq(NoteLinkEntity::getUserId, userId));
        List<NoteLinkEntity> pending = new ArrayList<>();
        for (NoteEntity note : notes) {
            pending.addAll(
                    buildLinks(note.getId(), userId, resolveTargetIds(activeIds, idByTitle, note.getContentMd())));
            if (pending.size() >= LINK_INSERT_BATCH) {
                insertLinks(pending);
                pending.clear();
            }
        }
        insertLinks(pending);
    }

    private List<NoteLinkEntity> buildLinks(Long sourceId, Long userId, Set<Long> targets) {
        targets.remove(sourceId);
        LocalDateTime now = LocalDateTime.now();
        List<NoteLinkEntity> links = new ArrayList<>(Math.min(targets.size(), MAX_LINKS_PER_NOTE));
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
            links.add(link);
        }
        return links;
    }

    /** Multi-row insert; the statement size stays bounded by the batch size. */
    private void insertLinks(List<NoteLinkEntity> links) {
        for (int start = 0; start < links.size(); start += LINK_INSERT_BATCH) {
            noteLinkMapper.insertBatch(links.subList(start, Math.min(links.size(), start + LINK_INSERT_BATCH)));
        }
    }

    private Set<Long> resolveTargetIds(Long userId, String contentMd) {
        LinkTargets targets = parseTargets(contentMd);
        Set<Long> idCandidates = new LinkedHashSet<>(targets.ids());
        for (String title : targets.titles()) {
            if (isNumericTitle(title)) {
                idCandidates.add(Long.valueOf(title));
            }
        }
        // Paths and numeric titles are both id lookups, so one query covers them.
        Set<Long> resolved = new LinkedHashSet<>(existingIds(userId, idCandidates));
        resolved.addAll(idsByTitle(userId, targets.titles()));
        return resolved;
    }

    private Set<Long> resolveTargetIds(Set<Long> activeIds, Map<String, Long> idByTitle, String contentMd) {
        LinkTargets targets = parseTargets(contentMd);
        Set<Long> resolved = new LinkedHashSet<>();
        for (Long id : targets.ids()) {
            if (activeIds.contains(id)) {
                resolved.add(id);
            }
        }
        for (String title : targets.titles()) {
            if (isNumericTitle(title)) {
                Long numeric = Long.valueOf(title);
                if (activeIds.contains(numeric)) {
                    resolved.add(numeric);
                }
            }
            Long byTitle = idByTitle.get(title);
            if (byTitle != null) {
                resolved.add(byTitle);
            }
        }
        return resolved;
    }

    private LinkTargets parseTargets(String contentMd) {
        Set<Long> ids = new LinkedHashSet<>();
        Set<String> titles = new LinkedHashSet<>();
        if (!StringUtils.hasText(contentMd)) {
            return new LinkTargets(ids, titles);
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
        return new LinkTargets(ids, titles);
    }

    private boolean isNumericTitle(String title) {
        return title.length() <= 18 && NUMERIC_TITLE.matcher(title).matches();
    }

    private record LinkTargets(Set<Long> ids, Set<String> titles) {}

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
