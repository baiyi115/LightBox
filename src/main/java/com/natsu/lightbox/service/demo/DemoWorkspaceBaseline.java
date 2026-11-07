package com.natsu.lightbox.service.demo;

import java.util.Map;

/**
 * What a warm workspace looked like right after it was cloned: the template page
 * key of every note and tag mapped to the id it was copied into, plus the image
 * key rewrite that points the release snapshot at this workspace's copies. A
 * recycled workspace is restored from this baseline and the release snapshot,
 * without cloning two thousand pages again.
 */
public record DemoWorkspaceBaseline(
        Map<String, Long> noteIds, Map<String, Long> tagIds, Map<String, String> imageReplacements) {

    public DemoWorkspaceBaseline {
        imageReplacements = imageReplacements == null ? Map.of() : Map.copyOf(imageReplacements);
    }
}
