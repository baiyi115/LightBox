package com.natsu.lightbox.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.natsu.lightbox.entity.AiConfigEntity;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

public interface AiConfigMapper extends BaseMapper<AiConfigEntity> {

    @Select("SELECT id FROM ai_config WHERE id = #{id} FOR UPDATE")
    Long lockById(@Param("id") Long id);
}
