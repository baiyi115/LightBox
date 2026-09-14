package com.natsu.lightbox.it;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.natsu.lightbox.controller.FileController;
import com.natsu.lightbox.security.SecurityConfig;
import com.natsu.lightbox.service.ImageService;
import com.natsu.lightbox.vo.ImageUploadResponse;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * HTTP-layer tests for /api/files/images: multipart upload through the real
 * security filter chain, covering happy path, oversized file and auth.
 */
@WebMvcTest(FileController.class)
@ActiveProfiles("test")
@Import({SecurityConfig.class, SecuritySliceTestConfig.class})
class FileControllerHttpTest extends AuthenticatedWebTest {

    @MockitoBean
    private ImageService imageService;

    @Test
    void uploadImageShouldReturnUrlAndMarkdown() throws Exception {
        when(imageService.uploadNoteImage(org.mockito.ArgumentMatchers.any()))
            .thenReturn(ImageUploadResponse.builder()
                .objectKey("note-images/abc.png")
                .fileName("abc.png")
                .contentType("image/png")
                .size(1024)
                .url("/api/public/files/note-images/abc.png")
                .markdown("![abc](/api/public/files/note-images/abc.png)")
                .build());

        MockMultipartFile file = new MockMultipartFile(
            "file", "abc.png", MediaType.IMAGE_PNG_VALUE, new byte[1024]);

        mockMvc.perform(multipart("/api/files/images")
                .file(file)
                .header("Authorization", authHeader()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.url").value("/api/public/files/note-images/abc.png"))
            .andExpect(jsonPath("$.data.markdown").exists());
    }

    @Test
    void uploadImageWithoutTokenShouldReturn401() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
            "file", "abc.png", MediaType.IMAGE_PNG_VALUE, new byte[1024]);

        mockMvc.perform(multipart("/api/files/images").file(file))
            .andExpect(status().isUnauthorized());
    }

    @Test
    void uploadUnsupportedTypeShouldReturn400() throws Exception {
        when(imageService.uploadNoteImage(org.mockito.ArgumentMatchers.any()))
            .thenThrow(new com.natsu.lightbox.common.exception.BusinessException(
                com.natsu.lightbox.common.ResultCode.BAD_REQUEST, "仅支持图片格式"));

        MockMultipartFile file = new MockMultipartFile(
            "file", "notes.txt", MediaType.TEXT_PLAIN_VALUE, "hello".getBytes());

        mockMvc.perform(multipart("/api/files/images")
                .file(file)
                .header("Authorization", authHeader()))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void uploadMissingFilePartShouldReturn400() throws Exception {
        mockMvc.perform(multipart("/api/files/images")
                .header("Authorization", authHeader()))
            .andExpect(status().isBadRequest());
    }
}
