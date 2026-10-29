package com.natsu.lightbox.entity;

import com.baomidou.mybatisplus.annotation.*;

import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("resource_manifest")
public class ResourceManifestEntity {
    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;
    private String keysJson;
    private String kind;
    private String status;
    private LocalDateTime createdAt;
}
