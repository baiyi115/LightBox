package com.natsu.lightbox.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.natsu.lightbox.entity.NoteTagEntity;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;

public interface NoteTagMapper extends BaseMapper<NoteTagEntity> {

    /** note_tag has no owner column; join through note to clear one workspace. */
    @Delete("DELETE nt FROM note_tag nt JOIN note n ON n.id = nt.note_id WHERE n.user_id = #{userId}")
    int deleteByNoteOwner(@Param("userId") Long userId);
}
