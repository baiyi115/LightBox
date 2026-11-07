package com.natsu.lightbox.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.natsu.lightbox.entity.NoteEntity;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

public interface NoteMapper extends BaseMapper<NoteEntity> {

    @Select("SELECT * FROM note WHERE id=#{id} FOR UPDATE")
    NoteEntity lockForAiTags(@Param("id") Long id);

    /**
     * Re-creates a page under the id it had in the template. Demo workspaces keep
     * their note ids across visitors, so a purged page must come back under the
     * old id or every /notes/ link and backlink pointing at it breaks.
     */
    @Insert(
            "INSERT INTO note (id, user_id, title, icon, cover, content_md, content_plain, parent_id, sort_order, "
                    + "is_pinned, version, summary, created_at, updated_at) VALUES (#{id}, #{userId}, #{title}, #{icon}, "
                    + "#{cover}, #{contentMd}, #{contentPlain}, #{parentId}, #{sortOrder}, #{pinned}, 0, #{summary}, "
                    + "#{createdAt}, #{updatedAt})")
    int insertWithId(NoteEntity note);

    /** Restores the stored template state of a page that a visitor changed or trashed. */
    @Update(
            "UPDATE note SET title=#{title}, icon=#{icon}, cover=#{cover}, content_md=#{contentMd}, "
                    + "content_plain=#{contentPlain}, parent_id=#{parentId}, sort_order=#{sortOrder}, "
                    + "is_pinned=#{pinned}, summary=#{summary}, summary_fingerprint=NULL, "
                    + "summary_generated_at=NULL, deleted_at=NULL, updated_at=#{updatedAt}, "
                    + "version=version+1 WHERE id=#{id} AND user_id=#{userId}")
    int restoreFromBaseline(NoteEntity note);

    @Select(
            "SELECT id, user_id, parent_id, title, icon, content_plain, is_pinned, sort_order, version, created_at, updated_at, deleted_at FROM note "
                    + "WHERE user_id = #{userId} "
                    + "AND deleted_at IS NULL "
                    + "AND (title LIKE CONCAT('%', #{keyword}, '%') "
                    + "OR content_plain LIKE CONCAT('%', #{keyword}, '%')) "
                    + "ORDER BY is_pinned DESC, updated_at DESC "
                    + "LIMIT #{limit} OFFSET #{offset}")
    List<NoteEntity> searchByLike(
            @Param("userId") Long userId,
            @Param("keyword") String keyword,
            @Param("limit") int limit,
            @Param("offset") int offset);

    @Select("SELECT COUNT(*) FROM note " + "WHERE user_id = #{userId} "
            + "AND deleted_at IS NULL "
            + "AND (title LIKE CONCAT('%', #{keyword}, '%') "
            + "OR content_plain LIKE CONCAT('%', #{keyword}, '%'))")
    long countByLike(@Param("userId") Long userId, @Param("keyword") String keyword);

    @Select(
            "SELECT id, user_id, parent_id, title, icon, content_plain, is_pinned, sort_order, version, created_at, updated_at, deleted_at FROM note "
                    + "WHERE user_id = #{userId} "
                    + "AND deleted_at IS NULL "
                    + "AND MATCH(title, content_plain) AGAINST (#{keyword}) "
                    + "ORDER BY MATCH(title, content_plain) AGAINST (#{keyword}) DESC, updated_at DESC "
                    + "LIMIT #{limit} OFFSET #{offset}")
    List<NoteEntity> searchByFulltext(
            @Param("userId") Long userId,
            @Param("keyword") String keyword,
            @Param("limit") int limit,
            @Param("offset") int offset);

    @Select("SELECT COUNT(*) FROM note " + "WHERE user_id = #{userId} "
            + "AND deleted_at IS NULL "
            + "AND MATCH(title, content_plain) AGAINST (#{keyword})")
    long countByFulltext(@Param("userId") Long userId, @Param("keyword") String keyword);

    @Select("SELECT (SELECT COUNT(*) FROM note "
            + "WHERE user_id = #{userId} AND id != #{noteId} AND content_md LIKE CONCAT('%', #{objectKey}, '%')) "
            + "+ (SELECT COUNT(*) FROM note_revision "
            + "WHERE user_id = #{userId} AND note_id != #{noteId} AND content_md LIKE CONCAT('%', #{objectKey}, '%'))")
    long countOtherImageReferences(
            @Param("userId") Long userId, @Param("noteId") Long noteId, @Param("objectKey") String objectKey);
}
