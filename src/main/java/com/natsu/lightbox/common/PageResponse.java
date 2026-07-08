package com.natsu.lightbox.common;

import java.util.List;
import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class PageResponse<T> {

    private long pageNum;
    private long pageSize;
    private long total;
    private List<T> records;
}

