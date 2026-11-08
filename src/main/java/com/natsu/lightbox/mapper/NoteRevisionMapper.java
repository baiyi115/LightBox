package com.natsu.lightbox.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.natsu.lightbox.entity.NoteRevisionEntity;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;

public interface NoteRevisionMapper extends BaseMapper<NoteRevisionEntity> {

    /** Demo clone: revision bodies are large, so the rows go in by chunk, not one by one. */
    @Insert(
            "<script>INSERT INTO note_revision (note_id, user_id, version_no, title, content_md, content_plain, "
                    + "parent_id, sort_order, is_pinned, created_at) VALUES "
                    + "<foreach item='r' collection='revisions' separator=','>"
                    + "(#{r.noteId}, #{r.userId}, #{r.versionNo}, #{r.title}, #{r.contentMd}, #{r.contentPlain}, "
                    + "#{r.parentId,jdbcType=BIGINT}, #{r.sortOrder}, #{r.pinned}, #{r.createdAt})"
                    + "</foreach></script>")
    int insertBatch(@Param("revisions") List<NoteRevisionEntity> revisions);
}
