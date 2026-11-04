package com.natsu.lightbox.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.common.PageResponse;
import com.natsu.lightbox.dto.NoteSearchRequest;
import com.natsu.lightbox.service.search.NoteSearchService;
import com.natsu.lightbox.vo.NoteSearchResponse;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class SearchControllerTest {

    @Mock
    private NoteSearchService noteSearchService;

    @Test
    void searchNotesShouldReturnPageResponse() {
        SearchController controller = new SearchController(noteSearchService);
        NoteSearchRequest request = new NoteSearchRequest();
        request.setKeyword("jwt");
        request.setPageNum(1);
        request.setPageSize(10);
        PageResponse<NoteSearchResponse> page = PageResponse.<NoteSearchResponse>builder()
                .pageNum(1)
                .pageSize(10)
                .total(1)
                .records(List.of(NoteSearchResponse.builder()
                        .noteId(100L)
                        .title("JWT")
                        .highlight("token flow")
                        .build()))
                .build();
        when(noteSearchService.search(request)).thenReturn(page);

        var response = controller.searchNotes(request);

        assertThat(response.getData()).isSameAs(page);
    }
}
