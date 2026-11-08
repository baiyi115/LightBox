package com.natsu.lightbox.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.natsu.lightbox.entity.AsyncTaskEntity;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

public interface AsyncTaskMapper extends BaseMapper<AsyncTaskEntity> {

    @Select("SELECT * FROM async_task " + "WHERE (status IN ('PENDING', 'RETRY_WAIT') AND next_run_at <= #{now}) "
            + "   OR (status = 'RUNNING' AND leased_until < #{now}) "
            + "ORDER BY next_run_at ASC, id ASC "
            + "LIMIT #{limit}")
    List<AsyncTaskEntity> findClaimableTasks(@Param("now") LocalDateTime now, @Param("limit") int limit);

    @Select("SELECT * FROM async_task " + "WHERE aggregate_type = #{aggregateType} "
            + "  AND aggregate_id = #{aggregateId} "
            + "  AND task_type = #{taskType} "
            + "  AND status IN ('PENDING', 'RETRY_WAIT') "
            + "LIMIT 1")
    AsyncTaskEntity findPendingOrRetryWaitTask(
            @Param("aggregateType") String aggregateType,
            @Param("aggregateId") Long aggregateId,
            @Param("taskType") String taskType);

    /**
     * The same lookup for several task types at once: one autosave enqueues up
     * to three derived tasks, and asking them one by one was three round trips.
     */
    @Select("<script>SELECT * FROM async_task " + "WHERE aggregate_type = #{aggregateType} "
            + "  AND aggregate_id = #{aggregateId} "
            + "  AND task_type IN "
            + "<foreach collection='taskTypes' item='taskType' open='(' separator=',' close=')'>#{taskType}</foreach> "
            + "  AND status IN ('PENDING', 'RETRY_WAIT') "
            + "ORDER BY id</script>")
    List<AsyncTaskEntity> findPendingOrRetryWaitTasks(
            @Param("aggregateType") String aggregateType,
            @Param("aggregateId") Long aggregateId,
            @Param("taskTypes") Collection<String> taskTypes);

    @Update("UPDATE async_task SET payload_json=#{payload}, fingerprint=#{fingerprint}, attempts=0, "
            + "status='PENDING', last_error=NULL, next_run_at=#{runAt}, updated_at=#{now} "
            + "WHERE id=#{id} AND status IN ('PENDING','RETRY_WAIT')")
    int mergePending(
            @Param("id") Long id,
            @Param("payload") String payload,
            @Param("fingerprint") String fingerprint,
            @Param("runAt") LocalDateTime runAt,
            @Param("now") LocalDateTime now);

    @Update("UPDATE async_task "
            + "SET status = 'RUNNING', lease_token = #{leaseToken}, leased_until = #{leasedUntil}, updated_at = #{now} "
            + "WHERE id = #{id} "
            + "  AND ((status IN ('PENDING', 'RETRY_WAIT') AND next_run_at <= #{now}) "
            + "       OR (status = 'RUNNING' AND leased_until < #{now}))")
    int acquireLease(
            @Param("id") Long id,
            @Param("leaseToken") String leaseToken,
            @Param("leasedUntil") LocalDateTime leasedUntil,
            @Param("now") LocalDateTime now);

    @Update("UPDATE async_task "
            + "SET status = 'SUCCEEDED', lease_token = NULL, leased_until = NULL, updated_at = #{now} "
            + "WHERE id = #{id} AND lease_token = #{leaseToken} AND status = 'RUNNING'")
    int markSucceeded(@Param("id") Long id, @Param("leaseToken") String leaseToken, @Param("now") LocalDateTime now);

    @Update("UPDATE async_task " + "SET status = 'RETRY_WAIT', attempts = #{attempts}, next_run_at = #{nextRunAt}, "
            + "    last_error = #{lastError}, lease_token = NULL, leased_until = NULL, updated_at = #{now} "
            + "WHERE id = #{id} AND lease_token = #{leaseToken} AND status = 'RUNNING'")
    int markRetryWait(
            @Param("id") Long id,
            @Param("leaseToken") String leaseToken,
            @Param("attempts") int attempts,
            @Param("nextRunAt") LocalDateTime nextRunAt,
            @Param("lastError") String lastError,
            @Param("now") LocalDateTime now);

    @Update("UPDATE async_task " + "SET status = 'DEAD', attempts = #{attempts}, last_error = #{lastError}, "
            + "    lease_token = NULL, leased_until = NULL, updated_at = #{now} "
            + "WHERE id = #{id} AND lease_token = #{leaseToken} AND status = 'RUNNING'")
    int markDead(
            @Param("id") Long id,
            @Param("leaseToken") String leaseToken,
            @Param("attempts") int attempts,
            @Param("lastError") String lastError,
            @Param("now") LocalDateTime now);

    @Update(
            "UPDATE async_task SET status='SKIPPED', last_error=#{reason}, lease_token=NULL, leased_until=NULL, updated_at=#{now} "
                    + "WHERE id=#{id} AND lease_token=#{token} AND status='RUNNING'")
    int markSkipped(
            @Param("id") Long id,
            @Param("token") String token,
            @Param("reason") String reason,
            @Param("now") LocalDateTime now);

    @Select("SELECT COUNT(*) FROM async_task WHERE status IN ('PENDING', 'RETRY_WAIT')")
    long countBacklog();
}
