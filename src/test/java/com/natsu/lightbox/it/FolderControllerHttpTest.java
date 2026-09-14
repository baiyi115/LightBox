package com.natsu.lightbox.it;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.natsu.lightbox.controller.FolderController;
import com.natsu.lightbox.security.SecurityConfig;
import com.natsu.lightbox.service.FolderService;
import com.natsu.lightbox.vo.FolderTreeNodeResponse;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * HTTP-layer tests for /api/folders through the real security filter chain:
 * requests carry a genuine signed JWT, so the 401/403 paths are the filter
 * chain's own verdicts, not stubs.
 */
@WebMvcTest(FolderController.class)
@ActiveProfiles("test")
@Import({SecurityConfig.class, SecuritySliceTestConfig.class})
class FolderControllerHttpTest extends AuthenticatedWebTest {

    @MockitoBean
    private FolderService folderService;

    @Test
    void createFolderShouldReturnId() throws Exception {
        when(folderService.createFolder(any())).thenReturn(5L);

        mockMvc.perform(post("/api/folders")
                .header("Authorization", authHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"新建文件夹\",\"parentId\":null}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andExpect(jsonPath("$.data").value(5));
    }

    @Test
    void createFolderWithBlankNameShouldReturn400() throws Exception {
        mockMvc.perform(post("/api/folders")
                .header("Authorization", authHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"  \"}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void createFolderWithNameOver64CharsShouldReturn400() throws Exception {
        mockMvc.perform(post("/api/folders")
                .header("Authorization", authHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"" + "x".repeat(65) + "\"}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void createFolderWithoutTokenShouldReturn401() throws Exception {
        mockMvc.perform(post("/api/folders")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"新建文件夹\"}"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    void updateFolderShouldSucceed() throws Exception {
        mockMvc.perform(put("/api/folders/5")
                .header("Authorization", authHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"改名\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0));

        verify(folderService).updateFolder(org.mockito.ArgumentMatchers.eq(5L), any());
    }

    @Test
    void deleteFolderShouldSucceed() throws Exception {
        mockMvc.perform(delete("/api/folders/5")
                .header("Authorization", authHeader()))
            .andExpect(status().isOk());

        verify(folderService).deleteFolder(5L);
    }

    @Test
    void deleteNonexistentFolderShouldReturn404() throws Exception {
        org.mockito.Mockito.doThrow(new com.natsu.lightbox.common.exception.BusinessException(
                com.natsu.lightbox.common.ResultCode.NOT_FOUND))
            .when(folderService).deleteFolder(99L);

        mockMvc.perform(delete("/api/folders/99")
                .header("Authorization", authHeader()))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value(404));
    }

    @Test
    void getFolderTreeShouldReturnNodes() throws Exception {
        when(folderService.getFolderTree()).thenReturn(List.of(
            FolderTreeNodeResponse.builder().id(1L).name("root").sortOrder(0).build()));

        mockMvc.perform(get("/api/folders/tree")
                .header("Authorization", authHeader()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data[0].name").value("root"));
    }

    @Test
    void getFolderTreeWithoutTokenShouldReturn401() throws Exception {
        mockMvc.perform(get("/api/folders/tree"))
            .andExpect(status().isUnauthorized());
    }
}
