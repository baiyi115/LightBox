package com.natsu.lightbox.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Data;

@Data
@TableName("demo_session")
public class DemoSessionEntity {

    @TableId
    private String id;

    @TableField("release_id")
    private Long releaseId;

    @TableField("user_id")
    private Long userId;

    private String type;
    private String status;
    private java.time.LocalDateTime cleaningUntil;

    @TableField("capabilities_json")
    private String capabilitiesJson;

    @TableField("ai_quota")
    private Integer aiQuota;

    @TableField("created_at")
    private LocalDateTime createdAt;

    @TableField("last_seen_at")
    private LocalDateTime lastSeenAt;

    @TableField("expires_at")
    private LocalDateTime expiresAt;

    @TableField("ip_hash")
    private String ipHash;

    /** Template page key to cloned note id, kept so a reused workspace can be restored. */
    @TableField("baseline_json")
    private String baselineJson;

    @TableField("default_note_id")
    private Long defaultNoteId;

    /** When the workspace was cloned; revisions created after this are visitor edits. */
    @TableField("prepared_at")
    private LocalDateTime preparedAt;
}
