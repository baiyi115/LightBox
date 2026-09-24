package com.natsu.lightbox.entity;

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
@TableName("ai_config")
public class AiConfigEntity {

    @TableId
    private Long id;

    @TableField("base_url")
    private String baseUrl;

    @TableField("api_key")
    private String apiKey;

    @TableField("model")
    private String model;

    @TableField("embedding_model")
    private String embeddingModel;

    @TableField("embedding_base_url")
    private String embeddingBaseUrl;

    @TableField("embedding_api_key")
    private String embeddingApiKey;

    @TableField("vector_search_enabled")
    private Boolean vectorSearchEnabled;

    @TableField("enabled")
    private Boolean enabled;

    @TableField("daily_free_quota")
    private Integer dailyFreeQuota;

    @TableField("updated_by")
    private Long updatedBy;

    @TableField("updated_at")
    private LocalDateTime updatedAt;
}
