package com.natsu.lightbox.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.dto.UpdateNoteShareRequest;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.entity.NoteShareEntity;
import com.natsu.lightbox.entity.UserEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.mapper.NoteShareMapper;
import com.natsu.lightbox.security.LoginUser;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

@ExtendWith(MockitoExtension.class)
class NoteShareServiceTest {

    @Mock
    private NoteShareMapper noteShareMapper;

    @Mock
    private NoteMapper noteMapper;

    @Mock
    private TagService tagService;

    private NoteShareService noteShareService;

    @BeforeAll
    static void initTableInfo() {
        if (TableInfoHelper.getTableInfo(NoteShareEntity.class) == null) {
            TableInfoHelper.initTableInfo(
                    new MapperBuilderAssistant(new MybatisConfiguration(), ""), NoteShareEntity.class);
        }
    }

    @BeforeEach
    void setUp() {
        noteShareService = new NoteShareService(noteShareMapper, noteMapper, tagService);

        UserEntity user = new UserEntity();
        user.setId(1L);
        user.setUsername("natsu");
        user.setPassword("pwd");
        LoginUser loginUser = new LoginUser(user);
        SecurityContextHolder.getContext()
                .setAuthentication(
                        new UsernamePasswordAuthenticationToken(loginUser, null, loginUser.getAuthorities()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void enableShareShouldCreateTokenForActiveNote() {
        when(noteMapper.selectOne(any())).thenReturn(buildNote());

        UpdateNoteShareRequest request = new UpdateNoteShareRequest();
        request.setExpiresAt(LocalDateTime.now().plusDays(7));

        var response = noteShareService.enableShare(100L, request);

        assertThat(response.getToken()).isNotBlank();
        assertThat(response.getEnabled()).isTrue();
        assertThat(response.getExpiresAt()).isEqualTo(request.getExpiresAt());

        ArgumentCaptor<NoteShareEntity> captor = ArgumentCaptor.forClass(NoteShareEntity.class);
        verify(noteShareMapper).insert(captor.capture());
        assertThat(captor.getValue().getNoteId()).isEqualTo(100L);
        assertThat(captor.getValue().getUserId()).isEqualTo(1L);
    }

    @Test
    void getPublicNoteShouldReturnReadonlyNoteWhenShareIsEnabled() {
        when(noteShareMapper.selectOne(any())).thenReturn(buildShare(null));
        when(noteMapper.selectOne(any())).thenReturn(buildNote());
        when(tagService.listTagsByNoteId(100L)).thenReturn(List.of());

        var response = noteShareService.getPublicNote("token");

        assertThat(response.getId()).isEqualTo(100L);
        assertThat(response.getTitle()).isEqualTo("Shared note");
        assertThat(response.getContentMd()).isEqualTo("# Shared");
    }

    @Test
    void getPublicNoteShouldRejectExpiredShare() {
        when(noteShareMapper.selectOne(any()))
                .thenReturn(buildShare(LocalDateTime.now().minusMinutes(1)));

        assertThatThrownBy(() -> noteShareService.getPublicNote("token"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Share does not exist");
    }

    @Test
    @SuppressWarnings("unchecked")
    void getShareShouldLookupShareByCurrentUser() {
        when(noteMapper.selectOne(any())).thenReturn(buildNote());

        noteShareService.getShare(100L);

        ArgumentCaptor<LambdaQueryWrapper<NoteShareEntity>> captor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(noteShareMapper).selectOne(captor.capture());
        assertThat(captor.getValue().getSqlSegment()).contains("note_id", "user_id");
    }

    @Test
    void getPublicNoteShouldRejectDeletedOrMissingNote() {
        when(noteShareMapper.selectOne(any())).thenReturn(buildShare(null));
        when(noteMapper.selectOne(any())).thenReturn(null);

        assertThatThrownBy(() -> noteShareService.getPublicNote("token"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Share does not exist");
    }

    private NoteEntity buildNote() {
        NoteEntity note = new NoteEntity();
        note.setId(100L);
        note.setUserId(1L);
        note.setTitle("Shared note");
        note.setContentMd("# Shared");
        note.setContentPlain("Shared");
        note.setUpdatedAt(LocalDateTime.of(2026, 7, 7, 12, 0));
        return note;
    }

    private NoteShareEntity buildShare(LocalDateTime expiresAt) {
        NoteShareEntity share = new NoteShareEntity();
        share.setId(1L);
        share.setNoteId(100L);
        share.setUserId(1L);
        share.setToken("token");
        share.setEnabled(true);
        share.setExpiresAt(expiresAt);
        return share;
    }
}
