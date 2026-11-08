package com.natsu.lightbox.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.natsu.lightbox.entity.NoteLinkEntity;
import com.natsu.lightbox.vo.NoteBacklinkResponse;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

public interface NoteLinkMapper extends BaseMapper<NoteLinkEntity> {

    /** One round trip for a page's whole outgoing edge set (up to 200 rows). */
    @Insert("<script>INSERT INTO note_link (user_id, source_id, target_id, created_at) VALUES "
            + "<foreach collection='links' item='link' separator=','>"
            + "(#{link.userId}, #{link.sourceId}, #{link.targetId}, #{link.createdAt})"
            + "</foreach></script>")
    int insertBatch(@Param("links") List<NoteLinkEntity> links);

    @Select("SELECT n.id, n.title, n.updated_at AS updatedAt " + "FROM note_link l JOIN note n ON n.id = l.source_id "
            + "WHERE l.user_id = #{userId} AND l.target_id = #{noteId} AND n.deleted_at IS NULL "
            + "ORDER BY n.updated_at DESC, n.id DESC LIMIT 50")
    List<NoteBacklinkResponse> findBacklinks(@Param("userId") Long userId, @Param("noteId") Long noteId);
}
