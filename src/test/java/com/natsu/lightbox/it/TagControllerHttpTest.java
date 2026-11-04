package com.natsu.lightbox.it;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.natsu.lightbox.controller.TagController;
import com.natsu.lightbox.security.SecurityConfig;
import com.natsu.lightbox.service.TagService;
import com.natsu.lightbox.vo.TagResponse;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * HTTP-layer tests for /api/tags and note-tag binding endpoints through the
 * real security filter chain with a genuine signed JWT.
 */
@WebMvcTest(TagController.class)
@ActiveProfiles("test")
@Import({SecurityConfig.class, SecuritySliceTestConfig.class})
class TagControllerHttpTest extends AuthenticatedWebTest {

    @MockitoBean
    private TagService tagService;

    @Test
    void createTagShouldReturnId() throws Exception {
        when(tagService.createTag(any())).thenReturn(7L);

        mockMvc.perform(post("/api/tags")
                        .header("Authorization", authHeader())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Java\",\"color\":\"#ff0000\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value(7));
    }

    @Test
    void createTagWithBlankNameShouldReturn400() throws Exception {
        mockMvc.perform(post("/api/tags")
                        .header("Authorization", authHeader())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void createDuplicateTagShouldReturn409() throws Exception {
        when(tagService.createTag(any()))
                .thenThrow(new com.natsu.lightbox.common.exception.BusinessException(
                        com.natsu.lightbox.common.ResultCode.CONFLICT));

        mockMvc.perform(post("/api/tags")
                        .header("Authorization", authHeader())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Java\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(409));
    }

    @Test
    void listTagsShouldReturnAll() throws Exception {
        when(tagService.listTags())
                .thenReturn(List.of(
                        TagResponse.builder()
                                .id(1L)
                                .name("Java")
                                .color("#ff0000")
                                .build(),
                        TagResponse.builder()
                                .id(2L)
                                .name("Redis")
                                .color("#00ff00")
                                .build()));

        mockMvc.perform(get("/api/tags").header("Authorization", authHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].name").value("Java"));
    }

    @Test
    void listTagsWithoutTokenShouldReturn401() throws Exception {
        mockMvc.perform(get("/api/tags")).andExpect(status().isUnauthorized());
    }

    @Test
    void updateTagShouldSucceed() throws Exception {
        mockMvc.perform(put("/api/tags/7")
                        .header("Authorization", authHeader())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Java SE\"}"))
                .andExpect(status().isOk());

        verify(tagService).updateTag(org.mockito.ArgumentMatchers.eq(7L), any());
    }

    @Test
    void deleteTagShouldSucceed() throws Exception {
        mockMvc.perform(delete("/api/tags/7").header("Authorization", authHeader()))
                .andExpect(status().isOk());

        verify(tagService).deleteTag(7L);
    }

    @Test
    void batchDeleteTagsShouldReturnCount() throws Exception {
        when(tagService.deleteTags(anyList())).thenReturn(2);

        mockMvc.perform(post("/api/tags/batch-delete")
                        .header("Authorization", authHeader())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tagIds\":[1,2]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value(2));
    }

    @Test
    void batchDeleteTagsWithNonPositiveIdShouldReturn400() throws Exception {
        mockMvc.perform(post("/api/tags/batch-delete")
                        .header("Authorization", authHeader())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tagIds\":[1,-2]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void bindTagsToNoteShouldSucceed() throws Exception {
        mockMvc.perform(post("/api/notes/100/tags")
                        .header("Authorization", authHeader())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tagIds\":[1,2,3]}"))
                .andExpect(status().isOk());

        verify(tagService).bindTags(org.mockito.ArgumentMatchers.eq(100L), any());
    }

    @Test
    void unbindTagFromNoteShouldSucceed() throws Exception {
        mockMvc.perform(delete("/api/notes/100/tags/3").header("Authorization", authHeader()))
                .andExpect(status().isOk());

        verify(tagService).unbindTag(100L, 3L);
    }

    @Test
    void cleanupUnusedTagsShouldReturnCount() throws Exception {
        when(tagService.deleteUnusedTags()).thenReturn(4);

        mockMvc.perform(post("/api/tags/unused/cleanup").header("Authorization", authHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value(4));
    }
}
