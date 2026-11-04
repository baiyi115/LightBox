package com.natsu.lightbox.service.demo;

import java.util.Map;

public record DemoCloneResult(
        Map<String, Long> folderIds,
        Map<String, Long> tagIds,
        Map<String, Long> noteIds,
        Map<String, Long> conversationIds) {}
