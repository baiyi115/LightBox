package com.natsu.lightbox.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.natsu.lightbox.common.AfterCommitExecutor;
import com.natsu.lightbox.dto.CreateNoteRequest;
import com.natsu.lightbox.dto.NoteQueryRequest;
import com.natsu.lightbox.dto.UpdateNoteRequest;
import com.natsu.lightbox.entity.FolderEntity;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.entity.UserEntity;
import com.natsu.lightbox.mapper.FolderMapper;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.mapper.NoteTagMapper;
import com.natsu.lightbox.service.search.NoteDocument;
import com.natsu.lightbox.service.demo.DemoAccessPolicy;
import com.natsu.lightbox.security.LoginUser;
import com.natsu.lightbox.vo.NoteDetailResponse;
import java.time.LocalDateTime;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import com.natsu.lightbox.service.ai.AIPipelineService;
import com.natsu.lightbox.service.search.NoteSearchService;

@ExtendWith(MockitoExtension.class)
class NoteServiceTest {

    @Mock
    private NoteMapper noteMapper;
    @Mock
    private FolderMapper folderMapper;
    @Mock
    private NoteTagMapper noteTagMapper;
    @Mock
    private TagService tagService;
    @Mock
    private NoteSearchService noteSearchService;
    @Mock
    private NoteRevisionService noteRevisionService;
    @Mock
    private NoteShareService noteShareService;
    @Mock
    private NoteCacheService cacheService;
    @Mock
    private AIPipelineService aiPipelineService;
    @Mock
    private DemoAccessPolicy demoAccessPolicy;
    private NoteService noteService;

    @BeforeEach
    void setUp() {
        NoteMutationSideEffects mutationSideEffects = new NoteMutationSideEffects(
            noteSearchService, aiPipelineService, new AfterCommitExecutor(), cacheService, demoAccessPolicy);
        noteService = new NoteService(
            noteMapper, folderMapper, noteTagMapper, tagService,
            noteRevisionService, noteShareService, cacheService, mutationSideEffects);
        lenient().when(cacheService.getOrLoad(anyString(), any(), any())).thenAnswer(invocation -> {
            Supplier<?> loader = invocation.getArgument(2);
            return loader.get();
        });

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
    void createNoteShouldPersistAndSyncSearch() {
        FolderEntity folder = new FolderEntity();
        folder.setId(2L);
        folder.setUserId(1L);
        when(folderMapper.selectOne(any())).thenReturn(folder);
        when(noteMapper.insert(any(NoteEntity.class))).thenAnswer(invocation -> {
            NoteEntity note = invocation.getArgument(0);
            note.setId(100L);
            return 1;
        });

        CreateNoteRequest request = new CreateNoteRequest();
        request.setTitle("Spring Boot Search");
        request.setContentMd("# ES\ncontent");
        request.setFolderId(2L);
        request.setPinned(true);
        request.setTagIds(List.of(11L, 12L));

        Long noteId = noteService.createNote(request);

        assertThat(noteId).isEqualTo(100L);
        verify(tagService).replaceNoteTags(100L, 1L, List.of(11L, 12L));
        verify(aiPipelineService).afterNoteSaved(any(NoteEntity.class));

        ArgumentCaptor<NoteDocument> documentCaptor = ArgumentCaptor.forClass(NoteDocument.class);
        verify(noteSearchService).sync(documentCaptor.capture());
        assertThat(documentCaptor.getValue().getNoteId()).isEqualTo(100L);
        assertThat(documentCaptor.getValue().getUserId()).isEqualTo(1L);
        assertThat(documentCaptor.getValue().getContentPlain()).contains("ES");
    }

    @Test
    void createNoteShouldAllowBlankContent() {
        when(noteMapper.insert(any(NoteEntity.class))).thenAnswer(invocation -> {
            NoteEntity note = invocation.getArgument(0);
            note.setId(101L);
            return 1;
        });

        CreateNoteRequest request = new CreateNoteRequest();
        request.setTitle("Blank note");
        request.setContentMd("");

        Long noteId = noteService.createNote(request);

        assertThat(noteId).isEqualTo(101L);
        ArgumentCaptor<NoteEntity> noteCaptor = ArgumentCaptor.forClass(NoteEntity.class);
        verify(noteMapper).insert(noteCaptor.capture());
        assertThat(noteCaptor.getValue().getContentMd()).isEmpty();
        assertThat(noteCaptor.getValue().getContentPlain()).isEmpty();
    }

    @Test
    void updateNoteShouldSkipSnapshotWhenNothingChanged() {
        NoteEntity noteEntity = new NoteEntity();
        noteEntity.setId(100L);
        noteEntity.setUserId(1L);
        noteEntity.setTitle("Spring Boot Search");
        noteEntity.setContentMd("# ES\ncontent");
        noteEntity.setContentPlain("ES content");
        noteEntity.setFolderId(2L);
        noteEntity.setSortOrder(0);
        noteEntity.setPinned(true);
        noteEntity.setUpdatedAt(LocalDateTime.of(2026, 7, 6, 11, 0));
        when(noteMapper.selectOne(any())).thenReturn(noteEntity);

        FolderEntity folder = new FolderEntity();
        folder.setId(2L);
        folder.setUserId(1L);
        when(folderMapper.selectOne(any())).thenReturn(folder);
        when(tagService.normalizeTagIds(List.of(11L, 12L))).thenReturn(java.util.Set.of(11L, 12L));
        when(tagService.getNoteTagIds(100L)).thenReturn(java.util.Set.of(11L, 12L));

        UpdateNoteRequest request = new UpdateNoteRequest();
        request.setTitle("Spring Boot Search");
        request.setContentMd("# ES\ncontent");
        request.setFolderId(2L);
        request.setPinned(true);
        request.setTagIds(List.of(11L, 12L));

        noteService.updateNote(100L, request);

        verify(noteRevisionService, never()).saveSnapshot(any(NoteEntity.class));
        verify(noteRevisionService, never()).saveSnapshotIfChanged(any(), any(), any(), any(), any(), any(), any(), any());
        verify(noteMapper, never()).updateById(any(NoteEntity.class));
        verify(noteSearchService, never()).sync(any(NoteDocument.class));
        verify(aiPipelineService, never()).afterNoteSaved(any(NoteEntity.class));
    }

    @Test
    void updateNoteShouldOnlyReplaceTagsWhenTagsChanged() {
        NoteEntity noteEntity = new NoteEntity();
        noteEntity.setId(100L);
        noteEntity.setUserId(1L);
        noteEntity.setTitle("Spring Boot Search");
        noteEntity.setContentMd("# ES\ncontent");
        noteEntity.setContentPlain("ES content");
        noteEntity.setFolderId(2L);
        noteEntity.setSortOrder(0);
        noteEntity.setPinned(true);
        noteEntity.setUpdatedAt(LocalDateTime.of(2026, 7, 6, 11, 0));
        when(noteMapper.selectOne(any())).thenReturn(noteEntity);

        FolderEntity folder = new FolderEntity();
        folder.setId(2L);
        folder.setUserId(1L);
        when(folderMapper.selectOne(any())).thenReturn(folder);
        when(tagService.normalizeTagIds(List.of(12L))).thenReturn(java.util.Set.of(12L));
        when(tagService.getNoteTagIds(100L)).thenReturn(java.util.Set.of(11L));

        UpdateNoteRequest request = new UpdateNoteRequest();
        request.setTitle("Spring Boot Search");
        request.setContentMd("# ES\ncontent");
        request.setFolderId(2L);
        request.setPinned(true);
        request.setTagIds(List.of(12L));

        noteService.updateNote(100L, request);

        verify(noteMapper).updateById(noteEntity);
        verify(tagService).replaceNoteTags(100L, 1L, java.util.Set.of(12L), java.util.Set.of(11L));
        verify(noteRevisionService, never()).saveSnapshotIfChanged(any(), any(), any(), any(), any(), any(), any(), any());
        verify(noteSearchService, never()).sync(any(NoteDocument.class));
        verify(aiPipelineService, never()).afterNoteSaved(any(NoteEntity.class));
        verify(cacheService).evict(NoteCacheService.noteDetailKey(1L, 100L));
        verify(cacheService).evictByPrefix(NoteCacheService.noteListPrefix(1L));
    }

    @Test
    void listNotesShouldFilterByTagWithoutPrefetchingNoteIds() {
        Page<NoteEntity> page = new Page<>(1, 20);
        page.setRecords(List.of());
        page.setTotal(0);
        when(noteMapper.selectPage(any(Page.class), any())).thenReturn(page);

        NoteQueryRequest request = new NoteQueryRequest();
        request.setPageNum(1L);
        request.setPageSize(20L);
        request.setTagId(12L);

        var response = noteService.listNotes(request);

        assertThat(response.getTotal()).isZero();
        verify(noteMapper).selectPage(any(Page.class), any());
        verify(noteTagMapper, never()).selectList(any());
    }

    @Test
    void getNoteDetailShouldReturnCachedUserScopedResponse() {
        NoteDetailResponse cached = NoteDetailResponse.builder()
            .id(100L)
            .title("Cached note")
            .contentMd("cached")
            .contentPlain("cached")
            .tags(List.of())
            .build();
        when(cacheService.getOrLoad(eq(NoteCacheService.noteDetailKey(1L, 100L)), any(), any()))
            .thenReturn(cached);

        NoteDetailResponse response = noteService.getNoteDetail(100L);

        assertThat(response.getTitle()).isEqualTo("Cached note");
        verify(noteMapper, never()).selectOne(any());
    }

    @Test
    void deleteNoteShouldMoveToTrashWithoutDeletingData() {
        NoteEntity noteEntity = buildExistingNote();
        when(noteMapper.selectOne(any())).thenReturn(noteEntity);

        noteService.deleteNote(100L);

        ArgumentCaptor<NoteEntity> noteCaptor = ArgumentCaptor.forClass(NoteEntity.class);
        verify(noteMapper).updateById(noteCaptor.capture());
        assertThat(noteCaptor.getValue().getDeletedAt()).isNotNull();
        verify(noteShareService).disableShare(100L, 1L);
        verify(noteSearchService).delete(100L, 1L);
        verify(noteTagMapper, never()).delete(any());
        verify(noteRevisionService, never()).deleteByNoteId(any());
        verify(noteMapper, never()).deleteById(any(Long.class));
    }

    @Test
    void restoreNoteShouldClearDeletedAtAndSyncSearch() {
        NoteEntity noteEntity = buildExistingNote();
        noteEntity.setDeletedAt(LocalDateTime.now().minusMinutes(1));
        when(noteMapper.selectOne(any())).thenReturn(noteEntity);

        noteService.restoreNote(100L);

        verify(noteMapper).update(isNull(), any());
        verify(noteMapper, never()).updateById(any(NoteEntity.class));
        assertThat(noteEntity.getDeletedAt()).isNull();
        verify(noteSearchService).sync(any(NoteDocument.class));
    }

    @Test
    void restoreNoteShouldDetachDeletedParent() {
        NoteEntity noteEntity = buildExistingNote();
        noteEntity.setParentId(99L);
        noteEntity.setDeletedAt(LocalDateTime.now().minusMinutes(1));
        when(noteMapper.selectOne(any())).thenReturn(noteEntity).thenReturn(null);

        noteService.restoreNote(100L);

        verify(noteMapper).update(isNull(), any());
        assertThat(noteEntity.getParentId()).isNull();
        assertThat(noteEntity.getDeletedAt()).isNull();
    }

    @Test
    void purgeNoteShouldDeleteDataPermanently() {
        when(noteMapper.selectOne(any())).thenReturn(buildExistingNote());

        noteService.purgeNote(100L);

        verify(noteShareService).disableShare(100L, 1L);
        verify(noteTagMapper).delete(any());
        verify(noteRevisionService).deleteByNoteId(100L);
        verify(noteMapper).deleteById(100L);
        verify(noteSearchService).delete(100L, 1L);
    }

    @Test
    void getNoteTreeShouldBuildNestedNodes() {
        NoteEntity parent = buildExistingNote();
        parent.setId(100L);
        parent.setTitle("Parent");
        parent.setSortOrder(2);

        NoteEntity child = buildExistingNote();
        child.setId(101L);
        child.setTitle("Child");
        child.setParentId(100L);
        child.setSortOrder(1);

        when(noteMapper.selectList(any())).thenReturn(List.of(parent, child));

        var tree = noteService.getNoteTree();

        assertThat(tree).hasSize(1);
        assertThat(tree.get(0).getTitle()).isEqualTo("Parent");
        assertThat(tree.get(0).getChildren()).extracting("title").containsExactly("Child");
    }

    private NoteEntity buildExistingNote() {
        NoteEntity noteEntity = new NoteEntity();
        noteEntity.setId(100L);
        noteEntity.setUserId(1L);
        noteEntity.setTitle("Spring Boot Search");
        noteEntity.setContentMd("# ES\ncontent");
        noteEntity.setContentPlain("ES content");
        noteEntity.setFolderId(2L);
        noteEntity.setSortOrder(0);
        noteEntity.setPinned(true);
        noteEntity.setCreatedAt(LocalDateTime.of(2026, 7, 6, 10, 0));
        noteEntity.setUpdatedAt(LocalDateTime.of(2026, 7, 6, 11, 0));
        return noteEntity;
    }
}

