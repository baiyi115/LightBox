package com.natsu.lightbox.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.natsu.lightbox.entity.NoteEntity;
import java.util.Collection;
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

    /**
     * Every ancestor of the given notes in one recursive query. Walking the tree
     * level by level costs one round trip per level, and a page of search hits
     * routinely spans three or four of them.
     */
    @Select(
            "<script>WITH RECURSIVE ancestors (id, parent_id, title, lvl) AS ("
                    + "SELECT id, parent_id, title, 0 FROM note WHERE user_id = #{userId} "
                    + "AND deleted_at IS NULL AND id IN "
                    + "<foreach item='id' collection='ids' open='(' separator=',' close=')'>#{id}</foreach>"
                    + " UNION ALL "
                    + "SELECT n.id, n.parent_id, n.title, a.lvl + 1 FROM note n "
                    + "JOIN ancestors a ON n.id = a.parent_id "
                    + "WHERE n.user_id = #{userId} AND n.deleted_at IS NULL AND a.lvl &lt; #{maxDepth}"
                    + ") SELECT id, parent_id, title FROM ancestors</script>")
    List<NoteEntity> selectAncestors(
            @Param("userId") Long userId, @Param("ids") Collection<Long> ids, @Param("maxDepth") int maxDepth);

    @Select("SELECT (SELECT COUNT(*) FROM note "
            + "WHERE user_id = #{userId} AND id != #{noteId} AND content_md LIKE CONCAT('%', #{objectKey}, '%')) "
            + "+ (SELECT COUNT(*) FROM note_revision "
            + "WHERE user_id = #{userId} AND note_id != #{noteId} AND content_md LIKE CONCAT('%', #{objectKey}, '%'))")
    long countOtherImageReferences(
            @Param("userId") Long userId, @Param("noteId") Long noteId, @Param("objectKey") String objectKey);

    /**
     * The same count for every image of one page in a single round trip. Deleting
     * a page used to issue one LIKE scan per embedded image.
     */
    @Select("<script>SELECT k.object_key AS objectKey, "
            + "(SELECT COUNT(*) FROM note n WHERE n.user_id = #{userId} AND n.id != #{noteId} "
            + "AND n.content_md LIKE CONCAT('%', k.object_key, '%')) "
            + "+ (SELECT COUNT(*) FROM note_revision r WHERE r.user_id = #{userId} AND r.note_id != #{noteId} "
            + "AND r.content_md LIKE CONCAT('%', k.object_key, '%')) AS refCount "
            + "FROM (<foreach collection='keys' item='key' separator=' UNION ALL '>"
            + "SELECT #{key} AS object_key</foreach>) k</script>")
    List<ImageReferenceCount> countOtherImageReferencesBatch(
            @Param("userId") Long userId, @Param("noteId") Long noteId, @Param("keys") Collection<String> keys);
}
