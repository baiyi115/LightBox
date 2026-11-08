package com.natsu.lightbox.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.natsu.lightbox.entity.NoteShareEntity;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;

public interface NoteShareMapper extends BaseMapper<NoteShareEntity> {

    /** Demo clone: shares only carry a token and a switch, so one statement covers all. */
    @Insert("<script>INSERT INTO note_share (note_id, user_id, token, enabled, expires_at, created_at, updated_at) "
            + "VALUES <foreach item='s' collection='shares' separator=','>"
            + "(#{s.noteId}, #{s.userId}, #{s.token}, #{s.enabled}, #{s.expiresAt,jdbcType=TIMESTAMP}, "
            + "#{s.createdAt}, #{s.updatedAt})</foreach></script>")
    int insertBatch(@Param("shares") List<NoteShareEntity> shares);
}
