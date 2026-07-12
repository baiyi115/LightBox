package com.natsu.lightbox.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.natsu.lightbox.entity.SiteConfigEntity;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

public interface SiteConfigMapper extends BaseMapper<SiteConfigEntity> {

    @Select("SELECT id FROM site_config WHERE id = #{id} FOR UPDATE")
    Long lockById(@Param("id") Long id);
}
