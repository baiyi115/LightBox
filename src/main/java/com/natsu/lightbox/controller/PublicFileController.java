package com.natsu.lightbox.controller;

import com.natsu.lightbox.service.ImageService;
import com.natsu.lightbox.service.storage.StoredImage;
import java.time.Duration;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/public/files")
public class PublicFileController {

    private final ImageService imageService;

    public PublicFileController(ImageService imageService) {
        this.imageService = imageService;
    }

    @GetMapping("/{*objectKey}")
    public ResponseEntity<InputStreamResource> downloadImage(@PathVariable String objectKey) {
        String normalizedKey = objectKey != null && objectKey.startsWith("/") ? objectKey.substring(1) : objectKey;
        StoredImage image = imageService.openPublicImage(normalizedKey);
        // Object keys are content-addressed, so the bytes behind a URL never change.
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(image.contentType()))
                .contentLength(image.contentLength())
                .cacheControl(
                        CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable())
                .body(new InputStreamResource(image.inputStream()));
    }
}
