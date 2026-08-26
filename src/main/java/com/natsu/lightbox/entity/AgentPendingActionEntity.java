package com.natsu.lightbox.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Data;

@Data
@TableName("agent_pending_action")
public class AgentPendingActionEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    @TableField("action_id")
    private String actionId;

    @TableField("user_id")
    private Long userId;

    @TableField("conversation_id")
    private Long conversationId;

    @TableField("run_id")
    private Long runId;

    @TableField("assistant_message_id")
    private Long assistantMessageId;

    @TableField("tool_call_id")
    private String toolCallId;

    @TableField("action_type")
    private String actionType;

    @TableField("payload_json")
    private String payloadJson;

    private String status;

    @TableField("expires_at")
    private LocalDateTime expiresAt;

    @TableField("created_at")
    private LocalDateTime createdAt;

    @TableField("updated_at")
    private LocalDateTime updatedAt;
}
