package com.natsu.lightbox.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Data;

@Data
@TableName("demo_release")
public class DemoReleaseEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Integer version;

    @TableField("snapshot_schema_version")
    private Integer snapshotSchemaVersion;

    @TableField("snapshot_json")
    private String snapshotJson;

    private String checksum;
    private String status;

    @TableField("created_by")
    private Long createdBy;

    @TableField("created_at")
    private LocalDateTime createdAt;

    @TableField("published_at")
    private LocalDateTime publishedAt;
}
