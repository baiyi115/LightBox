package com.natsu.lightbox.service.demo;

import java.util.List;

public record DemoCleanupTarget(String sessionId, Long userId, List<Long> noteIds) {
}
