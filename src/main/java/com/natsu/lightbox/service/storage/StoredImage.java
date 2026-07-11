package com.natsu.lightbox.service.storage;

import java.io.InputStream;

public record StoredImage(InputStream inputStream, String contentType, long contentLength) {
}
