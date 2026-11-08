package com.natsu.lightbox.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.natsu.lightbox.common.AfterCommitExecutor;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.entity.NoteRevisionEntity;
import com.natsu.lightbox.entity.UserEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.mapper.NoteRevisionMapper;
import com.natsu.lightbox.security.LoginUser;
import com.natsu.lightbox.service.async.AsyncTaskEnqueuer;
import com.natsu.lightbox.service.demo.DemoAccessPolicy;
import com.natsu.lightbox.service.search.vector.VectorSearchService;
import com.natsu.lightbox.service.storage.ResourceManifestStore;
import com.natsu.lightbox.vo.NoteRevisionResponse;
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
class NoteRevisionServiceTest {

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, NoteRevisionEntity.class);
        TableInfoHelper.initTableInfo(assistant, NoteEntity.class);
    }

    @Mock
    private NoteRevisionMapper noteRevisionMapper;

    @Mock
    private NoteMapper noteMapper;

    @Mock
    private AsyncTaskEnqueuer asyncTaskEnqueuer;

    @Mock
    private NoteCacheService cacheService;

    @Mock
    private DemoAccessPolicy demoAccessPolicy;

    @Mock
    private ResourceManifestStore resourceManifests;

    @Mock
    private VectorSearchService vectorSearchService;

    @Mock
    private NoteLinkService noteLinkService;

    private NoteRevisionService noteRevisionService;

    @BeforeEach
    void setUp() {
        NoteMutationSideEffects mutationSideEffects = new NoteMutationSideEffects(
                asyncTaskEnqueuer,
                new AfterCommitExecutor(),
                cacheService,
                demoAccessPolicy,
                resourceManifests,
                vectorSearchService);
        noteRevisionService =
                new NoteRevisionService(noteRevisionMapper, noteMapper, mutationSideEffects, noteLinkService);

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
    void listRevisionsShouldReturnPagedRecords() {
        NoteEntity noteEntity = buildCurrentNote();
        when(noteMapper.selectOne(any())).thenReturn(noteEntity);

        NoteRevisionEntity revisionEntity = new NoteRevisionEntity();
        revisionEntity.setId(21L);
        revisionEntity.setNoteId(100L);
        revisionEntity.setUserId(1L);
        revisionEntity.setVersionNo(2);
        revisionEntity.setTitle("Older title");
        revisionEntity.setContentPlain("Older plain text content");
        revisionEntity.setCreatedAt(LocalDateTime.of(2026, 7, 5, 22, 30));

        Page<NoteRevisionEntity> page = new Page<>(1, 10);
        page.setRecords(List.of(revisionEntity));
        page.setTotal(1);
        when(noteRevisionMapper.selectPage(any(Page.class), any())).thenReturn(page);

        var response = noteRevisionService.listRevisions(100L, 1, 10);

        assertThat(response.getTotal()).isEqualTo(1);
        assertThat(response.getRecords())
                .extracting(NoteRevisionResponse::getVersionNo)
                .containsExactly(2);
        assertThat(response.getRecords())
                .extracting(NoteRevisionResponse::getExcerpt)
                .containsExactly("Older plain text content");
    }

    @Test
    void getRevisionDetailShouldReturnSnapshot() {
        NoteEntity noteEntity = buildCurrentNote();
        when(noteMapper.selectOne(any())).thenReturn(noteEntity);

        NoteRevisionEntity revisionEntity = new NoteRevisionEntity();
        revisionEntity.setId(21L);
        revisionEntity.setNoteId(100L);
        revisionEntity.setUserId(1L);
        revisionEntity.setVersionNo(2);
        revisionEntity.setTitle("Older title");
        revisionEntity.setContentMd("# Older");
        revisionEntity.setContentPlain("Older");
        revisionEntity.setPinned(false);
        revisionEntity.setCreatedAt(LocalDateTime.of(2026, 7, 5, 22, 30));
        when(noteRevisionMapper.selectOne(any())).thenReturn(revisionEntity);

        NoteRevisionResponse response = noteRevisionService.getRevisionDetail(100L, 21L);

        assertThat(response.getVersionNo()).isEqualTo(2);
        assertThat(response.getContentMd()).isEqualTo("# Older");
    }

    @Test
    void restoreRevisionShouldCreateSnapshotAndSyncSearch() {
        NoteEntity currentNote = buildCurrentNote();
        when(noteMapper.selectOne(any())).thenReturn(currentNote);

        NoteRevisionEntity revisionEntity = new NoteRevisionEntity();
        revisionEntity.setId(21L);
        revisionEntity.setNoteId(100L);
        revisionEntity.setUserId(1L);
        revisionEntity.setVersionNo(2);
        revisionEntity.setTitle("Restored title");
        revisionEntity.setContentMd("# Restored");
        revisionEntity.setContentPlain("Restored plain text");
        revisionEntity.setPinned(false);
        revisionEntity.setCreatedAt(LocalDateTime.now().minusMinutes(5));
        when(noteRevisionMapper.selectOne(any())).thenReturn(revisionEntity);
        when(noteMapper.updateById(any(NoteEntity.class))).thenReturn(1);
        when(noteRevisionMapper.selectList(any()))
                .thenReturn(List.of(buildRevision(3L, 3, LocalDateTime.now().minusMinutes(1))))
                .thenReturn(List.of(
                        buildRevision(4L, 4, LocalDateTime.now().minusSeconds(1)),
                        buildRevision(3L, 3, LocalDateTime.now().minusMinutes(3)),
                        buildRevision(2L, 2, LocalDateTime.now().minusMinutes(4)),
                        buildRevision(1L, 1, LocalDateTime.now().minusMinutes(5))));

        noteRevisionService.restoreRevision(100L, 21L);

        ArgumentCaptor<NoteRevisionEntity> revisionCaptor = ArgumentCaptor.forClass(NoteRevisionEntity.class);
        verify(noteRevisionMapper).insert(revisionCaptor.capture());
        assertThat(revisionCaptor.getValue().getVersionNo()).isEqualTo(4);
        assertThat(revisionCaptor.getValue().getTitle()).isEqualTo("Current title");

        ArgumentCaptor<NoteEntity> noteCaptor = ArgumentCaptor.forClass(NoteEntity.class);
        verify(noteMapper).updateById(noteCaptor.capture());
        assertThat(noteCaptor.getValue().getTitle()).isEqualTo("Restored title");
        assertThat(noteCaptor.getValue().getContentMd()).isEqualTo("# Restored");
        assertThat(noteCaptor.getValue().getPinned()).isFalse();

        verify(asyncTaskEnqueuer).enqueueNoteAiTasks(noteCaptor.getValue());
    }

    @Test
    void restoreRevisionShouldClearTheParentWhenTheRevisionFallsBackToTheRoot() {
        NoteEntity currentNote = buildCurrentNote();
        currentNote.setParentId(55L);
        when(noteMapper.selectOne(any())).thenReturn(currentNote).thenReturn(null);

        NoteRevisionEntity revisionEntity = new NoteRevisionEntity();
        revisionEntity.setId(21L);
        revisionEntity.setNoteId(100L);
        revisionEntity.setUserId(1L);
        revisionEntity.setVersionNo(2);
        revisionEntity.setTitle("Restored title");
        revisionEntity.setContentMd("# Restored");
        revisionEntity.setContentPlain("Restored plain text");
        revisionEntity.setParentId(200L);
        revisionEntity.setSortOrder(3);
        revisionEntity.setPinned(false);
        revisionEntity.setCreatedAt(LocalDateTime.now().minusMinutes(5));
        when(noteRevisionMapper.selectOne(any())).thenReturn(revisionEntity);
        when(noteMapper.updateById(any(NoteEntity.class))).thenReturn(1);
        when(noteRevisionMapper.selectList(any()))
                .thenReturn(List.of(buildRevision(3L, 3, LocalDateTime.now().minusMinutes(1))))
                .thenReturn(List.of(buildRevision(3L, 3, LocalDateTime.now().minusMinutes(1))));

        noteRevisionService.restoreRevision(100L, 21L);

        ArgumentCaptor<NoteEntity> noteCaptor = ArgumentCaptor.forClass(NoteEntity.class);
        verify(noteMapper).updateById(noteCaptor.capture());
        assertThat(noteCaptor.getValue().getParentId()).isNull();
        assertThat(noteCaptor.getValue().getSortOrder()).isEqualTo(3);
        // updateById skips null fields, so the old parent has to be cleared explicitly.
        verify(noteMapper).update(isNull(), any());
    }

    @Test
    void restoreRevisionShouldThrowConflictWhenCasUpdateMatchesNoRows() {
        NoteEntity currentNote = buildCurrentNote();
        when(noteMapper.selectOne(any())).thenReturn(currentNote);

        NoteRevisionEntity revisionEntity = new NoteRevisionEntity();
        revisionEntity.setId(21L);
        revisionEntity.setNoteId(100L);
        revisionEntity.setUserId(1L);
        revisionEntity.setVersionNo(2);
        revisionEntity.setTitle("Restored title");
        revisionEntity.setContentMd("# Restored");
        revisionEntity.setContentPlain("Restored plain text");
        revisionEntity.setPinned(false);
        revisionEntity.setCreatedAt(LocalDateTime.now().minusMinutes(5));
        when(noteRevisionMapper.selectOne(any())).thenReturn(revisionEntity);
        when(noteMapper.updateById(any(NoteEntity.class))).thenReturn(0);

        org.junit.jupiter.api.Assertions.assertThrows(
                com.natsu.lightbox.common.exception.BusinessException.class,
                () -> noteRevisionService.restoreRevision(100L, 21L));
        // The pre-restore snapshot must not be written when the restore loses the race.
        verify(noteRevisionMapper, never()).insert(any(NoteRevisionEntity.class));
    }

    @Test
    void saveSnapshotIfChangedShouldSkipWhenContentUnchanged() {
        NoteEntity currentNote = buildCurrentNote();

        noteRevisionService.saveSnapshotIfChanged(
                currentNote, "Current title", "# Current", "Current plain text", null, 0, true);

        verify(noteRevisionMapper, never()).insert(any(NoteRevisionEntity.class));
    }

    @Test
    void saveSnapshotShouldTrimExpiredRevisions() {
        NoteEntity currentNote = buildCurrentNote();

        List<NoteRevisionEntity> revisions = java.util.stream.LongStream.rangeClosed(1, 21)
                .mapToObj(id -> {
                    NoteRevisionEntity entity = new NoteRevisionEntity();
                    entity.setId(id);
                    entity.setVersionNo((int) (22 - id));
                    entity.setCreatedAt(LocalDateTime.now().minusMinutes(10 + id));
                    return entity;
                })
                .toList();
        when(noteRevisionMapper.selectList(any()))
                .thenReturn(List.of(buildRevision(100L, 20, LocalDateTime.now().minusMinutes(5))))
                .thenReturn(revisions);

        noteRevisionService.saveSnapshot(currentNote);

        verify(noteRevisionMapper).deleteByIds(List.of(21L));
    }

    @Test
    void saveSnapshotIfChangedShouldMergeRecentChanges() {
        NoteEntity currentNote = buildCurrentNote();
        when(noteRevisionMapper.selectList(any()))
                .thenReturn(List.of(buildRevision(9L, 3, LocalDateTime.now().minusSeconds(10))));

        noteRevisionService.saveSnapshotIfChanged(
                currentNote, "Changed title", "# Current", "Current plain text", null, 0, true);

        verify(noteRevisionMapper, never()).insert(any(NoteRevisionEntity.class));
    }

    @Test
    void saveSnapshotIfChangedShouldSkipDuringActiveEditSession() {
        NoteEntity currentNote = buildCurrentNote();
        currentNote.setUpdatedAt(LocalDateTime.now().minusMinutes(1));

        noteRevisionService.saveSnapshotIfChanged(
                currentNote, "Changed title", "# Current", "Current plain text", null, 0, true);

        verify(noteRevisionMapper, never()).insert(any(NoteRevisionEntity.class));
    }

    private NoteEntity buildCurrentNote() {
        NoteEntity noteEntity = new NoteEntity();
        noteEntity.setId(100L);
        noteEntity.setUserId(1L);
        noteEntity.setTitle("Current title");
        noteEntity.setContentMd("# Current");
        noteEntity.setContentPlain("Current plain text");
        noteEntity.setSortOrder(0);
        noteEntity.setPinned(true);
        noteEntity.setUpdatedAt(LocalDateTime.of(2026, 7, 5, 22, 40));
        return noteEntity;
    }

    private NoteRevisionEntity buildRevision(Long id, int versionNo, LocalDateTime createdAt) {
        NoteRevisionEntity revisionEntity = new NoteRevisionEntity();
        revisionEntity.setId(id);
        revisionEntity.setVersionNo(versionNo);
        revisionEntity.setCreatedAt(createdAt);
        return revisionEntity;
    }
}
