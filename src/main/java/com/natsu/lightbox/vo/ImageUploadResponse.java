package com.natsu.lightbox.vo;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class ImageUploadResponse {

    private String objectKey;
    private String fileName;
    private String contentType;
    private long size;
    private String url;
    private String markdown;
}
