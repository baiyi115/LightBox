package com.natsu.lightbox.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.natsu.lightbox.entity.DemoSessionEntity;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

public interface DemoSessionMapper extends BaseMapper<DemoSessionEntity> {

    @Update("UPDATE demo_session SET status = 'CLEANING' WHERE id = #{id} AND status = 'ACTIVE'")
    int claimForCleanup(@Param("id") String id);

    @Update("UPDATE demo_session SET status = 'ACTIVE' WHERE id = #{id} AND status = 'CLEANING'")
    int releaseCleanupClaim(@Param("id") String id);
}
