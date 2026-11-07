package com.natsu.lightbox.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.natsu.lightbox.entity.DemoSessionEntity;
import java.time.LocalDateTime;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

public interface DemoSessionMapper extends BaseMapper<DemoSessionEntity> {

    @Update(
            "UPDATE demo_session SET status = 'CLEANING', cleaning_until=DATE_ADD(NOW(3), INTERVAL 5 MINUTE) WHERE id = #{id} AND (status = 'ACTIVE' OR (status='CLEANING' AND cleaning_until < NOW(3)))")
    int claimForCleanup(@Param("id") String id);

    @Update(
            "UPDATE demo_session SET status = 'CLEANING', cleaning_until=DATE_ADD(NOW(3), INTERVAL 5 MINUTE) WHERE id = #{id} AND status IN ('READY','PREPARING')")
    int claimReadyForCleanup(@Param("id") String id);

    /** Expired or superseded warm workspaces; a claim keeps two sweepers apart. */
    @Update(
            "UPDATE demo_session SET status = 'CLEANING', cleaning_until=DATE_ADD(NOW(3), INTERVAL 5 MINUTE) "
                    + "WHERE status = 'READY' AND (expires_at <= #{now} OR (release_id IS NOT NULL AND release_id <> #{releaseId})) "
                    + "ORDER BY created_at LIMIT #{limit}")
    int claimStaleReady(
            @Param("releaseId") Long releaseId, @Param("now") LocalDateTime now, @Param("limit") int limit);

    /**
     * Takes one warm workspace for the published release. SKIP LOCKED lets two
     * visitors claim different rows instead of waiting for each other.
     */
    @Select(
            "SELECT * FROM demo_session WHERE status = 'READY' AND release_id = #{releaseId} AND expires_at > #{now} "
                    + "ORDER BY created_at, id LIMIT 1 FOR UPDATE SKIP LOCKED")
    DemoSessionEntity claimReady(@Param("releaseId") Long releaseId, @Param("now") LocalDateTime now);

    @Select(
            "SELECT COUNT(*) FROM demo_session WHERE status = 'READY' AND release_id = #{releaseId} AND expires_at > #{now}")
    long countReady(@Param("releaseId") Long releaseId, @Param("now") LocalDateTime now);

    @Select("SELECT * FROM demo_session WHERE id=#{id} FOR UPDATE")
    DemoSessionEntity lockForCleanup(@Param("id") String id);

    @Update("UPDATE demo_session SET last_seen_at=#{now} WHERE id=#{id} AND status='ACTIVE' AND expires_at > #{now}")
    int touchActive(@Param("id") String id, @Param("now") LocalDateTime now);

    @Update("UPDATE demo_session SET status = 'ACTIVE' WHERE id = #{id} AND status = 'CLEANING'")
    int releaseCleanupClaim(@Param("id") String id);
}
