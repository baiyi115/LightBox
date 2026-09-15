package com.natsu.lightbox.it;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.natsu.lightbox.common.PageResponse;
import com.natsu.lightbox.controller.SearchController;
import com.natsu.lightbox.dto.NoteSearchRequest;
import com.natsu.lightbox.security.SecurityConfig;
import com.natsu.lightbox.service.ai.UserAiQuotaService;
import com.natsu.lightbox.service.search.NoteSearchService;
import com.natsu.lightbox.vo.AiSearchAnswerResponse;
import com.natsu.lightbox.vo.AiSearchReferenceResponse;
import com.natsu.lightbox.vo.NoteSearchResponse;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * HTTP-layer tests for the SearchController endpoints through the real security filter chain:
 * GET /api/search/notes (query parameters binding & pagination)
 * POST /api/search/ask (JSON body validation, AI quota consumption & answer payload)
 *
 * Generated with AI assistant and audited through human test review to fix:
 * 1. MockitoBean annotation alignment for Spring Boot 3.4
 * 2. GET request parameter mapping (query string vs request body)
 * 3. Blank question validation 400 assertion
 * 4. Quota service invocation verification with authenticated user ID
 */
@WebMvcTest(SearchController.class)
@ActiveProfiles("test")
@Import({SecurityConfig.class, SecuritySliceTestConfig.class})
class SearchControllerHttpTest extends AuthenticatedWebTest {

    @MockitoBean
    private NoteSearchService noteSearchService;

    @MockitoBean
    private UserAiQuotaService userAiQuotaService;

    @Test
    void searchNotesWithValidParamsShouldReturn200AndPage() throws Exception {
        PageResponse<NoteSearchResponse> page = PageResponse.<NoteSearchResponse>builder()
            .pageNum(1)
            .pageSize(10)
            .total(1)
            .records(List.of(NoteSearchResponse.builder()
                .noteId(101L)
                .title("Spring Security")
                .highlight("JWT authentication flow")
                .build()))
            .build();

        when(noteSearchService.search(any(NoteSearchRequest.class))).thenReturn(page);

        mockMvc.perform(get("/api/search/notes")
                .header("Authorization", authHeader())
                .param("keyword", "JWT")
                .param("pageNum", "1")
                .param("pageSize", "10"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andExpect(jsonPath("$.data.total").value(1))
            .andExpect(jsonPath("$.data.records[0].noteId").value(101))
            .andExpect(jsonPath("$.data.records[0].title").value("Spring Security"));
    }

    @Test
    void searchNotesWithoutAuthShouldReturn401() throws Exception {
        mockMvc.perform(get("/api/search/notes")
                .param("keyword", "JWT"))
            .andExpect(status().isUnauthorized());
    }

    @Test
    void askAiWithValidQuestionShouldConsumeQuotaAndReturnAnswer() throws Exception {
        AiSearchAnswerResponse answerResponse = AiSearchAnswerResponse.builder()
            .question("What is JWT?")
            .answer("JWT is JSON Web Token used for stateless authentication [1].")
            .references(List.of(AiSearchReferenceResponse.builder()
                .index(1)
                .noteId(101L)
                .title("Spring Security")
                .excerpt("JWT authentication flow")
                .build()))
            .build();

        when(noteSearchService.ask(any())).thenReturn(answerResponse);

        mockMvc.perform(post("/api/search/ask")
                .header("Authorization", authHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"question\":\"What is JWT?\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andExpect(jsonPath("$.data.question").value("What is JWT?"))
            .andExpect(jsonPath("$.data.references[0].noteId").value(101));

        verify(userAiQuotaService).consume(1L);
    }

    @Test
    void askAiWithBlankQuestionShouldReturn400() throws Exception {
        mockMvc.perform(post("/api/search/ask")
                .header("Authorization", authHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"question\":\"   \"}"))
            .andExpect(status().isBadRequest());
    }
}
