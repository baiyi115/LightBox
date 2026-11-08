package com.natsu.lightbox.it;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.natsu.lightbox.common.PageResponse;
import com.natsu.lightbox.controller.NoteController;
import com.natsu.lightbox.security.SecurityConfig;
import com.natsu.lightbox.service.NoteRevisionService;
import com.natsu.lightbox.service.NoteService;
import com.natsu.lightbox.vo.NoteDetailResponse;
import com.natsu.lightbox.vo.NoteSummaryResponse;
import com.natsu.lightbox.vo.NoteVersionResponse;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * HTTP-layer tests for the note CRUD endpoints through the real security
 * filter chain: create/update/delete/restore/purge, detail read, paging and
 * optimistic-lock conflict responses.
 */
@WebMvcTest(NoteController.class)
@ActiveProfiles("test")
@Import({SecurityConfig.class, SecuritySliceTestConfig.class})
class NoteControllerHttpTest extends AuthenticatedWebTest {

    @MockitoBean
    private NoteService noteService;

    @MockitoBean
    private com.natsu.lightbox.service.async.NoteAiCommandService aiCommands;

    @MockitoBean
    private NoteRevisionService noteRevisionService;

    @MockitoBean
    private com.natsu.lightbox.service.async.AsyncTaskQueryService asyncTaskQueryService;

    private static NoteVersionResponse version(Long id) {
        return NoteVersionResponse.builder().id(id).title("笔记标题").version(3L).build();
    }

    private static NoteDetailResponse detail(Long id) {
        return NoteDetailResponse.builder()
                .id(id)
                .title("笔记标题")
                .contentMd("# 内容")
                .version(3L)
                .build();
    }

    @Test
    void createNoteShouldReturnId() throws Exception {
        when(noteService.createNote(any())).thenReturn(42L);

        mockMvc.perform(post("/api/notes")
                        .header("Authorization", authHeader())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"笔记标题\",\"contentMd\":\"# 内容\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value(42));
    }

    @Test
    void createNoteWithBlankTitleShouldReturn400() throws Exception {
        mockMvc.perform(post("/api/notes")
                        .header("Authorization", authHeader())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"\",\"contentMd\":\"x\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void createNoteWithNullContentShouldReturn400() throws Exception {
        mockMvc.perform(post("/api/notes")
                        .header("Authorization", authHeader())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"标题\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void createNoteWithoutTokenShouldReturn401() throws Exception {
        mockMvc.perform(post("/api/notes")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"标题\",\"contentMd\":\"x\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void updateNoteShouldReturnDetail() throws Exception {
        when(noteService.updateNote(any(), any())).thenReturn(version(42L));

        mockMvc.perform(put("/api/notes/42")
                        .header("Authorization", authHeader())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"新标题\",\"contentMd\":\"# 新内容\",\"expectedVersion\":3}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value("笔记标题"))
                .andExpect(jsonPath("$.data.version").value(3))
                .andExpect(jsonPath("$.data.contentMd").doesNotExist());
    }

    @Test
    void updateNoteWithVersionConflictShouldReturn409() throws Exception {
        when(noteService.updateNote(any(), any()))
                .thenThrow(new com.natsu.lightbox.common.exception.BusinessException(
                        com.natsu.lightbox.common.ResultCode.CONFLICT, "笔记已被其他会话修改"));

        mockMvc.perform(put("/api/notes/42")
                        .header("Authorization", authHeader())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"新标题\",\"contentMd\":\"# 新内容\",\"expectedVersion\":1}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(409));
    }

    @Test
    void updateNonexistentNoteShouldReturn404() throws Exception {
        when(noteService.updateNote(any(), any()))
                .thenThrow(new com.natsu.lightbox.common.exception.BusinessException(
                        com.natsu.lightbox.common.ResultCode.NOT_FOUND));

        mockMvc.perform(put("/api/notes/999")
                        .header("Authorization", authHeader())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"新标题\",\"contentMd\":\"x\",\"expectedVersion\":1}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void updateNoteWithoutExpectedVersionShouldBeRejected() throws Exception {
        mockMvc.perform(put("/api/notes/42")
                        .header("Authorization", authHeader())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"新标题\",\"contentMd\":\"x\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void patchNoteMetaShouldDelegateToMetadataWrite() throws Exception {
        mockMvc.perform(patch("/api/notes/42")
                        .header("Authorization", authHeader())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pinned\":true}"))
                .andExpect(status().isOk());

        verify(noteService)
                .updateMeta(
                        org.mockito.ArgumentMatchers.eq(42L),
                        org.mockito.ArgumentMatchers.argThat(request -> Boolean.TRUE.equals(request.getPinned())));
    }

    @Test
    void deleteNoteShouldSucceed() throws Exception {
        mockMvc.perform(delete("/api/notes/42").header("Authorization", authHeader()))
                .andExpect(status().isOk());

        verify(noteService).deleteNote(42L);
    }

    @Test
    void getNoteDetailShouldReturnContent() throws Exception {
        when(noteService.getNoteDetail(42L)).thenReturn(detail(42L));

        mockMvc.perform(get("/api/notes/42").header("Authorization", authHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.contentMd").value("# 内容"));
    }

    @Test
    void getNoteDetailWithoutTokenShouldReturn401() throws Exception {
        mockMvc.perform(get("/api/notes/42")).andExpect(status().isUnauthorized());
    }

    @Test
    void listNotesShouldReturnPage() throws Exception {
        when(noteService.listNotes(any()))
                .thenReturn(PageResponse.<NoteSummaryResponse>builder()
                        .pageNum(1)
                        .pageSize(10)
                        .total(1)
                        .records(List.of(NoteSummaryResponse.builder()
                                .id(42L)
                                .title("笔记标题")
                                .build()))
                        .build());

        mockMvc.perform(get("/api/notes")
                        .header("Authorization", authHeader())
                        .param("pageNum", "1")
                        .param("pageSize", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].id").value(42));
    }

    @Test
    void getNoteTreeShouldReturnTheBodyTheServiceSerialized() throws Exception {
        // The controller returns the cached bytes as they are; the shape of the
        // envelope is NoteService's contract, covered there.
        when(noteService.getNoteTreeJson())
                .thenReturn(
                        "{\"code\":0,\"message\":\"Success\",\"data\":{\"nodes\":[],\"tags\":[{\"id\":3,\"name\":\"demo\"}]}}");

        mockMvc.perform(get("/api/notes/tree").header("Authorization", authHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.nodes").isArray())
                .andExpect(jsonPath("$.data.tags[0].name").value("demo"));
    }

    @Test
    void getNoteTreeShouldAnswerNotModifiedWhenTheEtagStillMatches() throws Exception {
        when(noteService.treeVersion()).thenReturn("12");

        mockMvc.perform(get("/api/notes/tree")
                        .header("Authorization", authHeader())
                        .header("If-None-Match", "W/\"12\""))
                .andExpect(status().isNotModified());

        verify(noteService, never()).getNoteTreeJson();
    }

    @Test
    void restoreNoteShouldSucceed() throws Exception {
        mockMvc.perform(post("/api/notes/42/restore").header("Authorization", authHeader()))
                .andExpect(status().isOk());

        verify(noteService).restoreNote(42L);
    }

    @Test
    void purgeNoteShouldSucceed() throws Exception {
        mockMvc.perform(delete("/api/notes/42/purge").header("Authorization", authHeader()))
                .andExpect(status().isOk());

        verify(noteService).purgeNote(42L);
    }

    @Test
    void listNoteHistoriesShouldReturnPage() throws Exception {
        when(noteRevisionService.listRevisions(42L, 1L, 10L))
                .thenReturn(PageResponse.<com.natsu.lightbox.vo.NoteRevisionResponse>builder()
                        .pageNum(1)
                        .pageSize(10)
                        .total(0)
                        .records(List.of())
                        .build());

        mockMvc.perform(get("/api/notes/42/histories")
                        .header("Authorization", authHeader())
                        .param("pageNum", "1")
                        .param("pageSize", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));
    }

    @Test
    void listNoteHistoriesWithZeroPageShouldReturn400() throws Exception {
        mockMvc.perform(get("/api/notes/42/histories")
                        .header("Authorization", authHeader())
                        .param("pageNum", "0")
                        .param("pageSize", "10"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void listNoteHistoriesWithOversizedPageShouldReturn400() throws Exception {
        mockMvc.perform(get("/api/notes/42/histories")
                        .header("Authorization", authHeader())
                        .param("pageNum", "1")
                        .param("pageSize", "101"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void getNoteTasksShouldReturnTaskList() throws Exception {
        when(asyncTaskQueryService.listTasksByNoteId(42L))
                .thenReturn(List.of(com.natsu.lightbox.vo.AsyncTaskResponse.builder()
                        .id(9L)
                        .taskType("AI_SUMMARY")
                        .status("RUNNING")
                        .attempts(0)
                        .maxAttempts(3)
                        .build()));

        mockMvc.perform(get("/api/notes/42/tasks").header("Authorization", authHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].status").value("RUNNING"))
                .andExpect(jsonPath("$.data[0].taskType").value("AI_SUMMARY"));
    }

    @Test
    void getNoteTasksForForeignNoteShouldReturn404() throws Exception {
        when(asyncTaskQueryService.listTasksByNoteId(43L))
                .thenThrow(new com.natsu.lightbox.common.exception.BusinessException(
                        com.natsu.lightbox.common.ResultCode.NOT_FOUND));

        mockMvc.perform(get("/api/notes/43/tasks").header("Authorization", authHeader()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(404));
    }

    @Test
    void getNoteTasksWithoutTokenShouldReturn401() throws Exception {
        mockMvc.perform(get("/api/notes/42/tasks")).andExpect(status().isUnauthorized());
    }
}
