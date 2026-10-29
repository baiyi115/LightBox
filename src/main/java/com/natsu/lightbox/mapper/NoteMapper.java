package com.natsu.lightbox.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.natsu.lightbox.entity.NoteEntity;
import java.util.List;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

public interface NoteMapper extends BaseMapper<NoteEntity> {

    @Select("SELECT * FROM note WHERE id=#{id} FOR UPDATE")
    NoteEntity lockForAiTags(@Param("id") Long id);

    @Select("SELECT id FROM note WHERE user_id = #{userId}")
    List<Long> selectIdsByUserId(@Param("userId") Long userId);

    @Select("SELECT id, user_id, folder_id, parent_id, title, content_plain, is_pinned, sort_order, version, created_at, updated_at, deleted_at FROM note " +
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

    @Select("SELECT id, user_id, folder_id, parent_id, title, content_plain, is_pinned, sort_order, version, created_at, updated_at, deleted_at FROM note " +
            "WHERE user_id = #{userId} " +
            "AND deleted_at IS NULL " +
            "AND MATCH(title, content_plain) AGAINST (#{keyword}) " +
            "ORDER BY MATCH(title, content_plain) AGAINST (#{keyword}) DESC, updated_at DESC " +
            "LIMIT #{limit} OFFSET #{offset}")
    List<NoteEntity> searchByFulltext(@Param("userId") Long userId,
                                      @Param("keyword") String keyword,
                                      @Param("limit") int limit,
                                      @Param("offset") int offset);

    @Select("SELECT COUNT(*) FROM note " +
            "WHERE user_id = #{userId} " +
            "AND deleted_at IS NULL " +
            "AND MATCH(title, content_plain) AGAINST (#{keyword})")
    long countByFulltext(@Param("userId") Long userId,
                         @Param("keyword") String keyword);

    @Select("SELECT (SELECT COUNT(*) FROM note " +
            "WHERE user_id = #{userId} AND id != #{noteId} AND content_md LIKE CONCAT('%', #{objectKey}, '%')) " +
            "+ (SELECT COUNT(*) FROM note_revision " +
            "WHERE user_id = #{userId} AND note_id != #{noteId} AND content_md LIKE CONCAT('%', #{objectKey}, '%'))")
    long countOtherImageReferences(@Param("userId") Long userId,
                                   @Param("noteId") Long noteId,
                                   @Param("objectKey") String objectKey);
}

