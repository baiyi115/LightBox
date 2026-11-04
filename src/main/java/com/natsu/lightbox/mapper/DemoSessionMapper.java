package com.natsu.lightbox.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.natsu.lightbox.entity.DemoSessionEntity;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

public interface DemoSessionMapper extends BaseMapper<DemoSessionEntity> {

    @Update(
            "UPDATE demo_session SET status = 'CLEANING', cleaning_until=DATE_ADD(NOW(3), INTERVAL 5 MINUTE) WHERE id = #{id} AND (status = 'ACTIVE' OR (status='CLEANING' AND cleaning_until < NOW(3)))")
    int claimForCleanup(@Param("id") String id);

    @org.apache.ibatis.annotations.Select("SELECT * FROM demo_session WHERE id=#{id} FOR UPDATE")
    com.natsu.lightbox.entity.DemoSessionEntity lockForCleanup(@Param("id") String id);

    @Update("UPDATE demo_session SET last_seen_at=#{now} WHERE id=#{id} AND status='ACTIVE' AND expires_at > #{now}")
    int touchActive(@Param("id") String id, @Param("now") java.time.LocalDateTime now);

    @Update("UPDATE demo_session SET status = 'ACTIVE' WHERE id = #{id} AND status = 'CLEANING'")
    int releaseCleanupClaim(@Param("id") String id);
}
