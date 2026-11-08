package com.natsu.lightbox.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.natsu.lightbox.entity.TagEntity;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;

public interface TagMapper extends BaseMapper<TagEntity> {

    /** Keeps the cloned tag ids stable so the stored workspace baseline stays valid. */
    @Insert("INSERT INTO tag (id, user_id, name, color) VALUES (#{id}, #{userId}, #{name}, #{color})")
    int insertWithId(
            @Param("id") Long id,
            @Param("userId") Long userId,
            @Param("name") String name,
            @Param("color") String color);

    /** Demo clone: one statement instead of one insert per tag; ids come back in order. */
    @Insert("<script>INSERT INTO tag (user_id, name, color) VALUES "
            + "<foreach item='t' collection='tags' separator=','>"
            + "(#{t.userId}, #{t.name}, #{t.color,jdbcType=VARCHAR})"
            + "</foreach></script>")
    @Options(useGeneratedKeys = true, keyProperty = "tags.id")
    int insertBatch(@Param("tags") List<TagEntity> tags);
}
