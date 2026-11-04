package com.natsu.lightbox.it;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.natsu.lightbox.controller.NoteShareController;
import com.natsu.lightbox.security.SecurityConfig;
import com.natsu.lightbox.service.NoteShareService;
import com.natsu.lightbox.vo.NoteShareResponse;
import com.natsu.lightbox.vo.PublicNoteResponse;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * HTTP-layer tests for note sharing: enable/get/disable on the authenticated
 * side, and the public token read which is permitAll in the security config.
 */
@WebMvcTest(NoteShareController.class)
@ActiveProfiles("test")
@Import({SecurityConfig.class, SecuritySliceTestConfig.class})
class NoteShareControllerHttpTest extends AuthenticatedWebTest {

    @MockitoBean
    private NoteShareService noteShareService;

    @Test
    void enableShareShouldReturnToken() throws Exception {
        when(noteShareService.enableShare(eq(42L), any()))
                .thenReturn(NoteShareResponse.builder()
                        .noteId(42L)
                        .token("share-token")
                        .enabled(true)
                        .build());

        mockMvc.perform(post("/api/notes/42/share")
                        .header("Authorization", authHeader())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.token").value("share-token"))
                .andExpect(jsonPath("$.data.enabled").value(true));
    }

    @Test
    void enableShareWithoutTokenShouldReturn401() throws Exception {
        mockMvc.perform(post("/api/notes/42/share")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void getShareShouldReturnState() throws Exception {
        when(noteShareService.getShare(42L))
                .thenReturn(NoteShareResponse.builder()
                        .noteId(42L)
                        .token("share-token")
                        .enabled(false)
                        .build());

        mockMvc.perform(get("/api/notes/42/share").header("Authorization", authHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled").value(false));
    }

    @Test
    void disableShareShouldSucceed() throws Exception {
        mockMvc.perform(delete("/api/notes/42/share").header("Authorization", authHeader()))
                .andExpect(status().isOk());

        verify(noteShareService).disableShare(42L);
    }

    @Test
    void getPublicNoteByTokenShouldWorkWithoutAuth() throws Exception {
        when(noteShareService.getPublicNote("share-token"))
                .thenReturn(PublicNoteResponse.builder()
                        .id(42L)
                        .title("公开笔记")
                        .contentMd("# 内容")
                        .build());

        mockMvc.perform(get("/api/public/shares/share-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value("公开笔记"));
    }

    @Test
    void getPublicNoteWithUnknownTokenShouldReturn404() throws Exception {
        when(noteShareService.getPublicNote("unknown"))
                .thenThrow(new com.natsu.lightbox.common.exception.BusinessException(
                        com.natsu.lightbox.common.ResultCode.NOT_FOUND));

        mockMvc.perform(get("/api/public/shares/unknown"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(404));
    }

    @Test
    void getPublicNoteForDisabledShareShouldReturn404() throws Exception {
        when(noteShareService.getPublicNote("disabled"))
                .thenThrow(new com.natsu.lightbox.common.exception.BusinessException(
                        com.natsu.lightbox.common.ResultCode.NOT_FOUND, "分享已关闭"));

        mockMvc.perform(get("/api/public/shares/disabled")).andExpect(status().isNotFound());
    }
}
