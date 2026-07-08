package com.natsu.lightbox.service.ai.mq;

import java.io.Serializable;
import lombok.Data;

@Data
public class AiTagMessage implements Serializable {

    private Long noteId;
    private Long userId;
    private String title;
    private String contentPlain;
}

