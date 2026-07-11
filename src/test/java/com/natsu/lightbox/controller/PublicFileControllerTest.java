package com.natsu.lightbox.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.natsu.lightbox.service.ImageService;
import com.natsu.lightbox.service.storage.StoredImage;
import java.io.ByteArrayInputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

@ExtendWith(MockitoExtension.class)
class PublicFileControllerTest {

    @Mock
    private ImageService imageService;

    @InjectMocks
    private PublicFileController controller;

    @Test
    void downloadImageShouldPreserveObjectMetadata() {
        String objectKey = "note-images/1/2026/07/11/example.png";
        StoredImage image = new StoredImage(
            new ByteArrayInputStream(new byte[] {1, 2, 3}),
            MediaType.IMAGE_PNG_VALUE,
            3
        );
        when(imageService.openPublicImage(objectKey)).thenReturn(image);

        ResponseEntity<InputStreamResource> response = controller.downloadImage(objectKey);

        assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.IMAGE_PNG);
        assertThat(response.getHeaders().getContentLength()).isEqualTo(3);
        assertThat(response.getHeaders().getCacheControl()).contains("public");
        assertThat(response.getBody()).isNotNull();
        verify(imageService).openPublicImage(objectKey);
    }

    @Test
    void shouldMapNestedImageObjectKey() throws Exception {
        String objectKey = "note-images/1/2026/07/11/example.png";
        when(imageService.openPublicImage(objectKey)).thenReturn(new StoredImage(
            new ByteArrayInputStream(new byte[] {1, 2, 3}),
            MediaType.IMAGE_PNG_VALUE,
            3
        ));
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(controller).build();

        mockMvc.perform(get("/api/public/files/" + objectKey))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Type", MediaType.IMAGE_PNG_VALUE))
            .andExpect(header().longValue("Content-Length", 3));

        verify(imageService).openPublicImage(objectKey);
    }
}
