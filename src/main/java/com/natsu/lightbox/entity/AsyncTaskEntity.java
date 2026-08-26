package com.natsu.lightbox.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("async_task")
public class AsyncTaskEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    @TableField("task_type")
    private String taskType;

    @TableField("aggregate_type")
    private String aggregateType;

    @TableField("aggregate_id")
    private Long aggregateId;

    @TableField("user_id")
    private Long userId;

    @TableField("payload_json")
    private String payloadJson;

    private String status;

    private String fingerprint;

    private Integer attempts;

    @TableField("max_attempts")
    private Integer maxAttempts;

    @TableField("next_run_at")
    private LocalDateTime nextRunAt;

    @TableField("last_error")
    private String lastError;

    @TableField("lease_token")
    private String leaseToken;

    @TableField("leased_until")
    private LocalDateTime leasedUntil;

    @TableField("created_at")
    private LocalDateTime createdAt;

    @TableField("updated_at")
    private LocalDateTime updatedAt;
}
