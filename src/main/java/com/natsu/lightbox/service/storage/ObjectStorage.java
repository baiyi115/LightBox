package com.natsu.lightbox.service.storage;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * The object store the workspace keeps its files in: note images, archive
 * snapshots and anything else addressed by an object key. Keys are
 * slash-separated, relative and already validated by the caller; the
 * implementation only has to keep them inside its own namespace.
 */
public interface ObjectStorage {

    /** Local disk, used for development and single-node deployments. */
    boolean isLocal();

    /** Top-level folder all image keys start with, e.g. {@code note-images}. */
    String imagePrefix();

    /** Public URL a browser can load the object from. */
    String publicUrl(String objectKey);

    /** Largest accepted image, in bytes. */
    long maxFileSize();

    void put(String objectKey, byte[] bytes, String contentType);

    /** Opens an object for streaming; missing or non-image objects raise NOT_FOUND. */
    StoredImage open(String objectKey);

    /** Lists keys under a prefix; an unavailable prefix yields an empty list. */
    List<String> list(String prefix);

    /** Lists keys under a prefix, raising instead of returning empty on failure. */
    List<String> listStrict(String prefix);

    void deleteByPrefix(String prefix);

    void deleteAll(Collection<String> objectKeys);

    /** Deletes one object, raising when the store cannot confirm the deletion. */
    void deleteStrict(String objectKey);

    /** Copies every object under one prefix into another; returns source → target. */
    Map<String, String> copyByPrefix(String sourcePrefix, String targetPrefix);

    /** Copies one object, raising when it cannot be copied. */
    void copyStrict(String sourceKey, String targetKey);

    static String normalizePrefix(String prefix) {
        String normalized = prefix.replace('\\', '/');
        while (normalized.startsWith("/")) {
            normalized = normalized.substring(1);
        }
        return normalized.endsWith("/") ? normalized : normalized + "/";
    }

    static String trimTrailingSlash(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }
}
