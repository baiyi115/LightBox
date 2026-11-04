package com.natsu.lightbox.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.entity.UserEntity;
import com.natsu.lightbox.security.LoginUser;
import com.natsu.lightbox.service.storage.MinioProperties;
import com.natsu.lightbox.service.storage.StoredImage;
import com.natsu.lightbox.vo.ImageUploadResponse;
import io.minio.GetObjectArgs;
import io.minio.GetObjectResponse;
import io.minio.MinioClient;
import io.minio.ListObjectsArgs;
import io.minio.RemoveObjectsArgs;
import io.minio.Result;
import io.minio.messages.Item;
import java.util.List;
import org.mockito.ArgumentCaptor;
import io.minio.PutObjectArgs;
import io.minio.StatObjectArgs;
import io.minio.StatObjectResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

@ExtendWith(MockitoExtension.class)
class ImageServiceTest {

    @Mock
    private MinioClient minioClient;

    private ImageService imageService;

    @BeforeEach
    void setUp() throws Exception {
        imageService = new ImageService(new com.natsu.lightbox.service.storage.MinioObjectStorage(
            minioClient,
            new MinioProperties(
                "http://127.0.0.1:9000",
                "http://cdn.lightbox.local",
                "minioadmin",
                "minioadmin",
                "lightbox",
                "note-images",
                5 * 1024 * 1024
            )
        ));

        UserEntity user = new UserEntity();
        user.setId(1L);
        user.setUsername("natsu");
        user.setPassword("pwd");
        LoginUser loginUser = new LoginUser(user);
        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken(loginUser, null, loginUser.getAuthorities()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void uploadNoteImageShouldReturnMarkdownLink() throws Exception {
        when(minioClient.bucketExists(any())).thenReturn(true);

        MockMultipartFile file = new MockMultipartFile(
            "file",
            "architecture.png",
            "image/png",
            new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00}
        );

        ImageUploadResponse response = imageService.uploadNoteImage(file);

        assertThat(response.getObjectKey()).contains("note-images/1/");
        assertThat(response.getUrl()).startsWith("http://cdn.lightbox.local/note-images/1/");
        assertThat(response.getMarkdown()).contains("![").contains(response.getUrl());
        verify(minioClient).putObject(any(PutObjectArgs.class));
    }

    @Test
    void deleteUserImagesShouldDeleteOnlyUserPrefix() throws Exception {
        Item item = org.mockito.Mockito.mock(Item.class);
        when(item.objectName()).thenReturn("note-images/7/2026/07/image.png");
        when(minioClient.listObjects(any(ListObjectsArgs.class)))
            .thenReturn(List.of(new Result<>(item)));
        when(minioClient.removeObjects(any(RemoveObjectsArgs.class))).thenReturn(List.of());

        imageService.deleteUserImages(7L);

        ArgumentCaptor<ListObjectsArgs> captor = ArgumentCaptor.forClass(ListObjectsArgs.class);
        verify(minioClient).listObjects(captor.capture());
        assertThat(captor.getValue().prefix()).isEqualTo("note-images/7/");
        verify(minioClient).removeObjects(any(RemoveObjectsArgs.class));
    }

    @Test
    void uploadNoteImageShouldRejectInvalidContentType() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
            "file",
            "script.svg",
            "image/svg+xml",
            "<svg/>".getBytes()
        );

        assertThatThrownBy(() -> imageService.uploadNoteImage(file))
            .isInstanceOf(BusinessException.class)
            .hasMessage("Only jpg, png, gif and webp images are supported");
        verify(minioClient, never()).putObject(any(PutObjectArgs.class));
    }

    @Test
    void uploadNoteImageShouldRejectMismatchedExtension() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
            "file",
            "architecture.jpg",
            "image/png",
            new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00}
        );

        assertThatThrownBy(() -> imageService.uploadNoteImage(file))
            .isInstanceOf(BusinessException.class)
            .hasMessage("Image extension does not match content type");
        verify(minioClient, never()).putObject(any(PutObjectArgs.class));
    }

    @Test
    void uploadNoteImageShouldRejectInvalidImageSignature() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
            "file",
            "architecture.png",
            "image/png",
            "not-a-real-png".getBytes()
        );

        assertThatThrownBy(() -> imageService.uploadNoteImage(file))
            .isInstanceOf(BusinessException.class)
            .hasMessage("Image file content is invalid");
        verify(minioClient, never()).putObject(any(PutObjectArgs.class));
    }

    @Test
    void uploadNoteImageShouldReportStorageUnavailableWhenBucketCheckFails() throws Exception {
        when(minioClient.bucketExists(any())).thenThrow(new IllegalStateException("minio unavailable"));

        MockMultipartFile file = new MockMultipartFile(
            "file",
            "architecture.png",
            "image/png",
            new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00}
        );

        assertThatThrownBy(() -> imageService.uploadNoteImage(file))
            .isInstanceOf(BusinessException.class)
            .hasMessage("Image storage is unavailable")
            .extracting("code")
            .isEqualTo(ResultCode.SERVICE_UNAVAILABLE.getCode());
        verify(minioClient, never()).putObject(any(PutObjectArgs.class));
    }

    @Test
    void openPublicImageShouldRejectKeysOutsideImagePrefix() {
        assertThatThrownBy(() -> imageService.openPublicImage("other/secret.png"))
            .isInstanceOf(BusinessException.class)
            .hasMessage("Invalid image path");

        verifyNoInteractions(minioClient);
    }

    @Test
    void openPublicImageShouldRejectTraversalPath() {
        assertThatThrownBy(() -> imageService.openPublicImage("note-images/../secret.png"))
            .isInstanceOf(BusinessException.class)
            .hasMessage("Invalid image path");

        verifyNoInteractions(minioClient);
    }

    @Test
    void openPublicImageShouldReturnStoredObjectMetadata() throws Exception {
        StatObjectResponse stat = org.mockito.Mockito.mock(StatObjectResponse.class);
        GetObjectResponse stream = org.mockito.Mockito.mock(GetObjectResponse.class);
        when(stat.contentType()).thenReturn("image/png");
        when(stat.size()).thenReturn(3L);
        when(minioClient.statObject(any(StatObjectArgs.class))).thenReturn(stat);
        when(minioClient.getObject(any(GetObjectArgs.class))).thenReturn(stream);

        StoredImage image = imageService.openPublicImage("note-images/1/example.png");

        assertThat(image.inputStream()).isSameAs(stream);
        assertThat(image.contentType()).isEqualTo("image/png");
        assertThat(image.contentLength()).isEqualTo(3L);
    }
}
