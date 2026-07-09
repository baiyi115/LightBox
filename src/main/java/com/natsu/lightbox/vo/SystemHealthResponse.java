package com.natsu.lightbox.vo;

import java.time.LocalDateTime;
import java.util.List;
import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class SystemHealthResponse {

    private String status;
    private LocalDateTime checkedAt;
    private List<DependencyHealth> dependencies;

    @Data
    @Builder
    public static class DependencyHealth {
        private String name;
        private String status;
        private String message;
    }
}
