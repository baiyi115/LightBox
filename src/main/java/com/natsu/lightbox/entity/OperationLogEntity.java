package com.natsu.lightbox.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Data;

@Data
@TableName("operation_log")
public class OperationLogEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    @TableField("user_id")
    private Long userId;

    @TableField("actor_user_id")
    private Long actorUserId;

    @TableField("subject_user_id")
    private Long subjectUserId;

    @TableField("demo_session_id")
    private String demoSessionId;

    private String module;

    @TableField("operation_type")
    private String operationType;

    private String description;

    @TableField("request_uri")
    private String requestUri;

    @TableField("request_method")
    private String requestMethod;

    private String ip;

    @TableField("created_at")
    private LocalDateTime createdAt;
}

