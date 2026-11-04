package com.natsu.lightbox.vo;

import java.time.LocalDateTime;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class NoteBacklinkResponse {

    private Long id;
    private String title;
    private LocalDateTime updatedAt;
}
