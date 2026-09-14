package com.natsu.lightbox.vo;

import java.time.LocalDateTime;
import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class AsyncTaskResponse {

    private Long id;

    private String taskType;

    private String status;

    private Integer attempts;

    private Integer maxAttempts;

    private LocalDateTime nextRunAt;

    private String lastError;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
