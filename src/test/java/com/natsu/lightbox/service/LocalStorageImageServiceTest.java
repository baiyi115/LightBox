package com.natsu.lightbox.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.entity.UserEntity;
import com.natsu.lightbox.security.LoginUser;
import com.natsu.lightbox.service.storage.LocalObjectStorage;
import com.natsu.lightbox.service.storage.LocalStorageProperties;
import com.natsu.lightbox.service.storage.StoredImage;
import com.natsu.lightbox.vo.ImageUploadResponse;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class LocalStorageImageServiceTest {

    @TempDir
    Path tempDir;

    private ImageService imageService;
    private LocalStorageProperties properties;

    @BeforeEach
    void setUp() {
        properties = new LocalStorageProperties(
            tempDir.resolve("uploads").toString(),
            "/api/public/files",
            "note-images",
            5 * 1024 * 1024
        );
        imageService = new ImageService(new LocalObjectStorage(properties));

        UserEntity user = new UserEntity();
        user.setId(42L);
        user.setUsername("testuser");
        LoginUser loginUser = new LoginUser(user);
        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken(loginUser, null, loginUser.getAuthorities()));
    }

    @Test
    void deletingReferencedImagesCannotRemoveAnotherUsersOrReleaseFiles() throws Exception {
        Path root = tempDir.resolve("uploads");
        String own = "note-images/42/aa/test.png", foreign = "note-images/99/aa/test.png";
        String release = "note-images/42/releases/v1/test.png";
        for (String key : List.of(own, foreign, release)) {
            Files.createDirectories(root.resolve(key).getParent()); Files.write(root.resolve(key), new byte[] {1});
        }
        imageService.deleteOwnedObjects(42L, List.of(own, foreign, release, "note-images/42/../99/aa/test.png"));
        assertThat(root.resolve(own)).doesNotExist(); assertThat(root.resolve(foreign)).exists(); assertThat(root.resolve(release)).exists();
    }

    @AfterEach
    void tearDown() throws Exception {
        SecurityContextHolder.clearContext();
        Path uploadDir = tempDir.resolve("uploads");
        if (Files.exists(uploadDir)) {
            try (var walk = Files.walk(uploadDir)) {
                walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                    try {
                        Files.deleteIfExists(p);
                    } catch (Exception ignored) {
                    }
                });
            }
        }
    }

    @Test
    void uploadNoteImageShouldCreateFileWithSha256Sharding() throws Exception {
        byte[] validPng = new byte[] {
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x01, 0x02, 0x03
        };
        MockMultipartFile file = new MockMultipartFile(
            "file", "screenshot.png", "image/png", validPng
        );

        ImageUploadResponse response = imageService.uploadNoteImage(file);

        assertThat(response.getObjectKey()).startsWith("note-images/42/");
        assertThat(response.getUrl()).isEqualTo("/api/public/files/" + response.getObjectKey());
        assertThat(response.getMarkdown()).contains(response.getUrl());

        // Verify file was written to disk with sharding
        Path storedFile = tempDir.resolve("uploads").resolve(response.getObjectKey());
        assertThat(Files.exists(storedFile)).isTrue();
        assertThat(Files.readAllBytes(storedFile)).isEqualTo(validPng);

        // Verify SHA-256 sharded path structure: note-images/42/{s1}/{s2}/{hash}.png
        String[] parts = response.getObjectKey().split("/");
        assertThat(parts).hasSize(5);
        assertThat(parts[0]).isEqualTo("note-images");
        assertThat(parts[1]).isEqualTo("42");
        assertThat(parts[2]).hasSize(2); // shard 1
        assertThat(parts[3]).hasSize(2); // shard 2
        assertThat(parts[4]).endsWith(".png");
    }

    @Test
    void openPublicImageShouldReadFromDisk() throws Exception {
        byte[] validPng = new byte[] {
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x11, 0x22
        };
        MockMultipartFile file = new MockMultipartFile(
            "file", "cat.png", "image/png", validPng
        );

        ImageUploadResponse upload = imageService.uploadNoteImage(file);
        StoredImage stored = imageService.openPublicImage(upload.getObjectKey());

        assertThat(stored.contentType()).isEqualTo("image/png");
        assertThat(stored.contentLength()).isEqualTo(validPng.length);

        try (InputStream is = stored.inputStream()) {
            assertThat(is.readAllBytes()).isEqualTo(validPng);
        }
    }

    @Test
    void openPublicImageShouldRejectPathTraversal() {
        assertThatThrownBy(() -> imageService.openPublicImage("note-images/../../etc/passwd"))
            .isInstanceOf(BusinessException.class);
    }

    @Test
    void deleteUserImagesShouldIsolateOtherUsers() throws Exception {
        byte[] png = new byte[] {
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00
        };

        // Upload for user 42
        ImageUploadResponse upload42 = imageService.uploadNoteImage(
            new MockMultipartFile("file", "user42.png", "image/png", png)
        );

        // Upload for user 99
        UserEntity user99 = new UserEntity();
        user99.setId(99L);
        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken(new LoginUser(user99), null, List.of()));

        ImageUploadResponse upload99 = imageService.uploadNoteImage(
            new MockMultipartFile("file", "user99.png", "image/png", png)
        );

        // Delete user 42's images
        imageService.deleteUserImages(42L);

        Path file42 = tempDir.resolve("uploads").resolve(upload42.getObjectKey());
        Path file99 = tempDir.resolve("uploads").resolve(upload99.getObjectKey());

        assertThat(Files.exists(file42)).isFalse();
        assertThat(Files.exists(file99)).isTrue();
    }

    @Test
    void copyByPrefixShouldDuplicateFilesUnderNewUser() throws Exception {
        byte[] png = new byte[] {
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x55
        };
        ImageUploadResponse upload = imageService.uploadNoteImage(
            new MockMultipartFile("file", "template.png", "image/png", png)
        );

        var copied = imageService.copyByPrefix("note-images/42/", "note-images/88/");
        assertThat(copied).isNotEmpty();

        List<String> user88Files = imageService.listByPrefix("note-images/88/");
        assertThat(user88Files).hasSize(1);
        assertThat(user88Files.get(0)).startsWith("note-images/88/");
    }
}
