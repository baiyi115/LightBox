package com.natsu.lightbox.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.entity.FolderEntity;
import com.natsu.lightbox.entity.UserEntity;
import com.natsu.lightbox.mapper.FolderMapper;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.security.LoginUser;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

@ExtendWith(MockitoExtension.class)
class FolderServiceTest {

    @Mock
    private FolderMapper folderMapper;
    @Mock
    private NoteMapper noteMapper;

    private FolderService folderService;

    @BeforeEach
    void setUp() {
        folderService = new FolderService(folderMapper, noteMapper);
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
    void deleteFolderShouldRejectWhenFolderHasChildren() {
        FolderEntity folder = new FolderEntity();
        folder.setId(10L);
        folder.setUserId(1L);
        folder.setName("Backend");

        when(folderMapper.selectOne(any())).thenReturn(folder);
        when(folderMapper.selectObjs(any())).thenReturn(List.of(11L));

        assertThatThrownBy(() -> folderService.deleteFolder(10L))
            .isInstanceOf(BusinessException.class)
            .hasMessage("Folder contains child folders");

        verify(noteMapper, never()).selectObjs(any());
    }
}

