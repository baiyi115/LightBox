package com.natsu.lightbox.vo;

import java.util.List;

/**
 * The workspace's structure in one answer: the page tree plus the tag list.
 * Both are small, per-user and stamped by the same version, so the first screen
 * pays one request and one auth check for the pair. The tag list is a plain
 * snapshot — a rename, delete or create bumps the version, which also changes
 * the ETag, so a revalidated client never keeps tags it no longer has.
 */
public record NoteTreeResponse(List<NoteTreeNodeResponse> nodes, List<TagResponse> tags) {}
