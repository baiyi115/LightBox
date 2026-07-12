package com.natsu.lightbox.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Data;

@Data
@TableName("demo_config")
public class DemoConfigEntity {

    @TableId
    private Long id;

    private Boolean enabled;

    @TableField("template_user_id")
    private Long templateUserId;

    @TableField("published_release_id")
    private Long publishedReleaseId;

    private String title;
    private String notice;

    @TableField("default_note_key")
    private String defaultNoteKey;

    @TableField("suggested_prompts_json")
    private String suggestedPromptsJson;

    @TableField("capabilities_json")
    private String capabilitiesJson;

    @TableField("session_ttl_minutes")
    private Integer sessionTtlMinutes;

    @TableField("max_active_sessions")
    private Integer maxActiveSessions;

    @TableField("session_ai_quota")
    private Integer sessionAiQuota;

    @TableField("daily_ai_quota")
    private Integer dailyAiQuota;

    @TableField("updated_by")
    private Long updatedBy;

    @TableField("updated_at")
    private LocalDateTime updatedAt;
}
