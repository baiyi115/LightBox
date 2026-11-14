package com.natsu.lightbox.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Data;

@Data
@TableName("agent_run")
public class AgentRunEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    @TableField("conversation_id")
    private Long conversationId;

    @TableField("user_id")
    private Long userId;

    private String status;

    @TableField("assistant_message_id")
    private Long assistantMessageId;

    @TableField("events_complete")
    private Boolean eventsComplete;

    @TableField("last_event_seq")
    private Long lastEventSeq;

    @TableField("trigger_type")
    private String triggerType;

    @TableField("input_query")
    private String inputQuery;

    @TableField("current_note_id")
    private Long currentNoteId;

    @TableField("error_message")
    private String errorMessage;

    @TableField("started_at")
    private LocalDateTime startedAt;

    @TableField("finished_at")
    private LocalDateTime finishedAt;

    @TableField("created_at")
    private LocalDateTime createdAt;

    @TableField("updated_at")
    private LocalDateTime updatedAt;
}
