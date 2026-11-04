package com.natsu.lightbox.service.async;

import com.natsu.lightbox.entity.AsyncTaskEntity;

public interface AsyncTaskHandler {
    AsyncTaskType type();

    void handle(AsyncTaskEntity task) throws Exception;
}
