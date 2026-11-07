package com.natsu.lightbox.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.natsu.lightbox.entity.TagEntity;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;

public interface TagMapper extends BaseMapper<TagEntity> {

    /** Keeps the cloned tag ids stable so the stored workspace baseline stays valid. */
    @Insert("INSERT INTO tag (id, user_id, name, color) VALUES (#{id}, #{userId}, #{name}, #{color})")
    int insertWithId(@Param("id") Long id, @Param("userId") Long userId, @Param("name") String name,
            @Param("color") String color);
}
