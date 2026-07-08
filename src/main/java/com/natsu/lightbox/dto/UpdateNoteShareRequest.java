package com.natsu.lightbox.dto;

import java.time.LocalDateTime;
import lombok.Data;

@Data
public class UpdateNoteShareRequest {

    private LocalDateTime expiresAt;
}
