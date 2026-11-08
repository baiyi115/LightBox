package com.natsu.lightbox.mapper;

import lombok.Data;

/** How many other rows still reference one image object key. */
@Data
public class ImageReferenceCount {

    private String objectKey;
    private long refCount;
}
