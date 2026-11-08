package com.natsu.lightbox.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.natsu.lightbox.entity.NoteTagEntity;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;

public interface NoteTagMapper extends BaseMapper<NoteTagEntity> {

    /** note_tag has no owner column; join through note to clear one workspace. */
    @Delete("DELETE nt FROM note_tag nt JOIN note n ON n.id = nt.note_id WHERE n.user_id = #{userId}")
    int deleteByNoteOwner(@Param("userId") Long userId);

    /** Demo clone: one statement instead of one insert per link row. */
    @Insert("<script>INSERT INTO note_tag (note_id, tag_id) VALUES "
            + "<foreach item='t' collection='noteTags' separator=','>(#{t.noteId}, #{t.tagId})</foreach>"
            + "</script>")
    int insertBatch(@Param("noteTags") List<NoteTagEntity> noteTags);
}
