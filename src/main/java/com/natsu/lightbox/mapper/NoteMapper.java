package com.natsu.lightbox.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.natsu.lightbox.entity.NoteEntity;
import java.util.List;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

public interface NoteMapper extends BaseMapper<NoteEntity> {

    @Select("SELECT id FROM note WHERE user_id = #{userId}")
    List<Long> selectIdsByUserId(@Param("userId") Long userId);

    @Select("SELECT * FROM note " +
            "WHERE user_id = #{userId} " +
            "AND deleted_at IS NULL " +
            "AND (title LIKE CONCAT('%', #{keyword}, '%') " +
            "OR content_plain LIKE CONCAT('%', #{keyword}, '%')) " +
            "ORDER BY is_pinned DESC, updated_at DESC " +
            "LIMIT #{limit} OFFSET #{offset}")
    List<NoteEntity> searchByLike(@Param("userId") Long userId,
                                  @Param("keyword") String keyword,
                                  @Param("limit") int limit,
                                  @Param("offset") int offset);

    @Select("SELECT COUNT(*) FROM note " +
            "WHERE user_id = #{userId} " +
            "AND deleted_at IS NULL " +
            "AND (title LIKE CONCAT('%', #{keyword}, '%') " +
            "OR content_plain LIKE CONCAT('%', #{keyword}, '%'))")
    long countByLike(@Param("userId") Long userId,
                     @Param("keyword") String keyword);
}

