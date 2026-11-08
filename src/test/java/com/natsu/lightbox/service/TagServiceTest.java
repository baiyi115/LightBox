package com.natsu.lightbox.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.dto.BindNoteTagsRequest;
import com.natsu.lightbox.dto.CreateTagRequest;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.entity.NoteTagEntity;
import com.natsu.lightbox.entity.TagEntity;
import com.natsu.lightbox.entity.UserEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.mapper.NoteTagMapper;
import com.natsu.lightbox.mapper.TagMapper;
import com.natsu.lightbox.security.LoginUser;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

@ExtendWith(MockitoExtension.class)
class TagServiceTest {

    @Mock
    private TagMapper tagMapper;

    @Mock
    private NoteMapper noteMapper;

    @Mock
    private NoteTagMapper noteTagMapper;

    @Mock
    private NoteCacheService cacheService;

    private TagService tagService;

    @BeforeEach
    void setUp() {
        tagService = new TagService(tagMapper, noteMapper, noteTagMapper, cacheService);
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
    void recommendationFromOlderVersionMustNotChangeCurrentTags() {
        var source = new NoteEntity();
        source.setId(100L);
        source.setUserId(1L);
        source.setVersion(7L);
        var latest = new NoteEntity();
        latest.setId(100L);
        latest.setUserId(1L);
        latest.setVersion(8L);
        when(noteMapper.lockForAiTags(100L)).thenReturn(latest);
        assertThatThrownBy(() -> tagService.applyRecommendedTagsForVersion(source, List.of("AI")))
                .isInstanceOf(com.natsu.lightbox.service.async.TaskSkippedException.class);
        org.mockito.Mockito.verifyNoInteractions(tagMapper, noteTagMapper, cacheService);
    }

    @Test
    void createTagShouldRejectDuplicateName() {
        CreateTagRequest request = new CreateTagRequest();
        request.setName("Java");
        request.setColor("#fff");

        when(tagMapper.selectCount(any())).thenReturn(1L);

        assertThatThrownBy(() -> tagService.createTag(request))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Tag name already exists");
    }

    @Test
    void replaceNoteTagsShouldSkipRewriteWhenTagsUnchanged() {
        NoteTagEntity first = new NoteTagEntity();
        first.setNoteId(100L);
        first.setTagId(11L);
        NoteTagEntity second = new NoteTagEntity();
        second.setNoteId(100L);
        second.setTagId(12L);
        when(noteTagMapper.selectList(any())).thenReturn(List.of(first, second));

        tagService.replaceNoteTags(100L, 1L, Set.of(11L, 12L), null);

        verify(noteTagMapper, never()).delete(any());
        verify(noteTagMapper, never()).insert(any(NoteTagEntity.class));
        assertThat(tagService.getNoteTagIds(100L)).containsExactlyInAnyOrder(11L, 12L);
    }

    @Test
    void applyRecommendedTagsShouldSkipRewriteWhenRecommendationsAlreadyBound() {
        NoteEntity note = new NoteEntity();
        note.setId(100L);
        note.setUserId(1L);
        when(noteMapper.selectOne(any())).thenReturn(note);

        TagEntity firstTag = new TagEntity();
        firstTag.setId(11L);
        firstTag.setUserId(1L);
        firstTag.setName("Java");
        TagEntity secondTag = new TagEntity();
        secondTag.setId(12L);
        secondTag.setUserId(1L);
        secondTag.setName("Spring");
        when(tagMapper.selectList(any())).thenReturn(List.of(firstTag, secondTag));

        NoteTagEntity firstLink = new NoteTagEntity();
        firstLink.setNoteId(100L);
        firstLink.setTagId(11L);
        NoteTagEntity secondLink = new NoteTagEntity();
        secondLink.setNoteId(100L);
        secondLink.setTagId(12L);
        when(noteTagMapper.selectList(any())).thenReturn(List.of(firstLink, secondLink));

        tagService.applyRecommendedTags(100L, 1L, List.of("Java", "Spring"));

        verify(noteTagMapper, never()).delete(any());
        verify(noteTagMapper, never()).insert(any(NoteTagEntity.class));
        verify(tagMapper, never()).insert(any(TagEntity.class));
        verify(cacheService, never()).evictNoteLists(any());
    }

    @Test
    void bindTagsShouldEvictNoteCaches() {
        NoteEntity note = new NoteEntity();
        note.setId(100L);
        note.setUserId(1L);
        when(noteMapper.selectOne(any())).thenReturn(note);

        TagEntity tag = new TagEntity();
        tag.setId(11L);
        tag.setUserId(1L);
        tag.setName("Java");
        when(tagMapper.selectBatchIds(Set.of(11L))).thenReturn(List.of(tag));
        when(noteTagMapper.selectList(any())).thenReturn(List.of());

        BindNoteTagsRequest request = new BindNoteTagsRequest();
        request.setTagIds(List.of(11L));

        tagService.bindTags(100L, request);

        verify(cacheService).evictNoteLists(1L);
    }

    @Test
    void deleteTagsShouldRejectForeignTagSelection() {
        TagEntity ownTag = new TagEntity();
        ownTag.setId(11L);
        ownTag.setUserId(1L);
        TagEntity foreignTag = new TagEntity();
        foreignTag.setId(12L);
        foreignTag.setUserId(2L);
        when(tagMapper.selectBatchIds(Set.of(11L, 12L))).thenReturn(List.of(ownTag, foreignTag));

        assertThatThrownBy(() -> tagService.deleteTags(List.of(11L, 12L)))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Tag selection is invalid");

        verify(noteTagMapper, never()).delete(any());
        verify(tagMapper, never()).delete(any());
    }

    @Test
    void deleteUnusedTagsShouldOnlyDeleteTagsWithoutLinks() {
        TagEntity usedTag = new TagEntity();
        usedTag.setId(11L);
        usedTag.setUserId(1L);
        TagEntity unusedTag = new TagEntity();
        unusedTag.setId(12L);
        unusedTag.setUserId(1L);
        when(tagMapper.selectList(any())).thenReturn(List.of(usedTag, unusedTag));

        NoteTagEntity link = new NoteTagEntity();
        link.setNoteId(100L);
        link.setTagId(11L);
        when(noteTagMapper.selectList(any())).thenReturn(List.of(link));

        assertThat(tagService.deleteUnusedTags()).isEqualTo(1);
        verify(tagMapper).delete(any());
        // The tree payload carries the tag list, so its ETag has to move.
        verify(cacheService).evictNoteLists(1L);
    }

    @Test
    void createTagShouldEvictSoTheNewTagReachesRevalidatingClients() {
        CreateTagRequest request = new CreateTagRequest();
        request.setName("Java");
        request.setColor("#fff");
        when(tagMapper.insert(any(TagEntity.class))).thenAnswer(invocation -> {
            TagEntity tag = invocation.getArgument(0);
            tag.setId(9L);
            return 1;
        });

        assertThat(tagService.createTag(request)).isEqualTo(9L);
        verify(cacheService).evictNoteLists(1L);
    }
}
