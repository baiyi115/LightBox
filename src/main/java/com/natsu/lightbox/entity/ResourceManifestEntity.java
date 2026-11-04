package com.natsu.lightbox.entity;

import com.baomidou.mybatisplus.annotation.*;
import java.time.LocalDateTime;
import lombok.Data;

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
