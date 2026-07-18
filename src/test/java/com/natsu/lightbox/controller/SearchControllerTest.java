package com.natsu.lightbox.controller;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.dto.SearchIndexRepairRequest;
import com.natsu.lightbox.entity.UserEntity;
import com.natsu.lightbox.security.LoginUser;
import com.natsu.lightbox.service.search.NoteSearchService;
import com.natsu.lightbox.service.SearchIndexMaintenanceService;
import com.natsu.lightbox.vo.SearchIndexRepairResponse;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

@ExtendWith(MockitoExtension.class)
class SearchControllerTest {

    @Mock
    private NoteSearchService noteSearchService;
    @Mock
    private SearchIndexMaintenanceService searchIndexMaintenanceService;

    private SearchController controller;

    @BeforeEach
    void setUp() {
        controller = new SearchController(noteSearchService, searchIndexMaintenanceService);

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
    void repairIndexShouldDefaultAiRebuildToFalse() {
        SearchIndexRepairResponse result = SearchIndexRepairResponse.builder()
            .indexedNotes(1)
            .build();
        when(searchIndexMaintenanceService.repairUserIndex(1L, false)).thenReturn(result);

        var response = controller.repairIndex(null);

        verify(searchIndexMaintenanceService).repairUserIndex(1L, false);
        Assertions.assertThat(response.getData()).isSameAs(result);
    }

    @Test
    void repairIndexShouldPassAiRebuildFlag() {
        SearchIndexRepairRequest request = new SearchIndexRepairRequest();
        request.setRebuildAiIndex(true);
        SearchIndexRepairResponse result = SearchIndexRepairResponse.builder()
            .indexedNotes(2)
            .aiRebuildRequested(true)
            .build();
        when(searchIndexMaintenanceService.repairUserIndex(1L, true)).thenReturn(result);

        var response = controller.repairIndex(request);

        verify(searchIndexMaintenanceService).repairUserIndex(1L, true);
        Assertions.assertThat(response.getData()).isSameAs(result);
    }
}
