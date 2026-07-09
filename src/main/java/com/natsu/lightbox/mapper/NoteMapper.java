package com.natsu.lightbox.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.natsu.lightbox.entity.NoteEntity;
import java.util.List;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

public interface NoteMapper extends BaseMapper<NoteEntity> {

    /**
     * Database-level LIKE fallback search when Elasticsearch is unavailable.
     * Searches by keyword in title and content_plain, scoped to a user,
     * excluding soft-deleted notes. Returns limited results sorted by pinned
     * status and update time.
     */
    @Select("SELECT * FROM note " +
            "WHERE user_id = #{userId} " +
            "AND deleted_at IS NULL " +
            "AND (title LIKE CONCAT('%', #{keyword}, '%') " +
            "OR content_plain LIKE CONCAT('%', #{keyword}, '%')) " +
            "ORDER BY is_pinned DESC, updated_at DESC " +
            "LIMIT #{limit}")
    List<NoteEntity> searchByLike(@Param("userId") Long userId,
                                  @Param("keyword") String keyword,
                                  @Param("limit") int limit);
}

