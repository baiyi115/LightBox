package com.natsu.lightbox.service.agent;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/** Lists owned pages without treating relevance rank or import timestamps as event dates. */
@Component
public class AgentNoteBrowser {
    private final NoteMapper noteMapper;
    private final ObjectMapper objectMapper;

    public AgentNoteBrowser(NoteMapper noteMapper, ObjectMapper objectMapper) {
        this.noteMapper = noteMapper;
        this.objectMapper = objectMapper;
    }

    Page list(
            Long userId, Long parentId, String titleContains, String dateFrom, String dateTo, String cursor, int limit)
            throws Exception {
        String from = parseDate(dateFrom);
        String to = parseDate(dateTo);
        if (from != null && to != null && from.compareTo(to) > 0) {
            throw new IllegalArgumentException("date_from must be on or before date_to");
        }
        String keyword = StringUtils.hasText(titleContains) ? titleContains.trim() : null;
        String scope = objectMapper.writeValueAsString(java.util.Arrays.asList(parentId, keyword, from, to));
        Cursor after = null;
        if (StringUtils.hasText(cursor)) {
            after = objectMapper.readValue(Base64.getUrlDecoder().decode(cursor), Cursor.class);
            if (!scope.equals(after.scope()) || after.title() == null || after.id() == null) {
                throw new IllegalArgumentException("Cursor does not match this listing scope");
            }
        }
        if (parentId != null && parentId != 0) {
            NoteEntity parent = noteMapper.selectById(parentId);
            if (parent == null || !Objects.equals(userId, parent.getUserId()) || parent.getDeletedAt() != null) {
                throw new IllegalArgumentException("Parent page does not exist");
            }
        }
        LambdaQueryWrapper<NoteEntity> query = new LambdaQueryWrapper<NoteEntity>()
                .select(NoteEntity::getId, NoteEntity::getTitle, NoteEntity::getParentId, NoteEntity::getVersion)
                .eq(NoteEntity::getUserId, userId)
                .isNull(NoteEntity::getDeletedAt)
                .isNull(parentId != null && parentId == 0, NoteEntity::getParentId)
                .eq(parentId != null && parentId != 0, NoteEntity::getParentId, parentId);
        if (keyword != null) {
            query.apply(
                    "title LIKE {0} ESCAPE '!'",
                    "%" + keyword.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%");
        }
        if (from != null || to != null) {
            query.apply("title REGEXP '^[0-9]{4}-[0-9]{2}-[0-9]{2}( |$)'");
            query.ge(from != null, NoteEntity::getTitle, from);
            query.lt(
                    to != null,
                    NoteEntity::getTitle,
                    to == null ? null : LocalDate.parse(to).plusDays(1).toString());
        }
        if (after != null) {
            Cursor position = after;
            query.and(q -> q.lt(NoteEntity::getTitle, position.title())
                    .or(n -> n.eq(NoteEntity::getTitle, position.title()).lt(NoteEntity::getId, position.id())));
        }
        query.orderByDesc(NoteEntity::getTitle, NoteEntity::getId).last("LIMIT " + (limit + 1));
        List<NoteEntity> rows = noteMapper.selectList(query);
        return new Page(rows.stream().limit(limit).toList(), rows.size() > limit, scope);
    }

    String cursor(Page page, NoteEntity last) throws Exception {
        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(objectMapper
                        .writeValueAsString(new Cursor(page.scope(), last.getTitle(), last.getId()))
                        .getBytes(StandardCharsets.UTF_8));
    }

    private String parseDate(String value) {
        return StringUtils.hasText(value) ? LocalDate.parse(value).toString() : null;
    }

    record Cursor(String scope, String title, Long id) {}

    record Page(List<NoteEntity> notes, boolean hasMore, String scope) {}
}
