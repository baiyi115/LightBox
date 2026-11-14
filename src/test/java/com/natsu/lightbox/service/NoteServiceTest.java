package com.natsu.lightbox.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.common.AfterCommitExecutor;
import com.natsu.lightbox.dto.CreateNoteRequest;
import com.natsu.lightbox.dto.MoveNoteRequest;
import com.natsu.lightbox.dto.NoteQueryRequest;
import com.natsu.lightbox.dto.UpdateNoteMetaRequest;
import com.natsu.lightbox.dto.UpdateNoteRequest;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.entity.UserEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.mapper.NoteTagMapper;
import com.natsu.lightbox.security.LoginUser;
import com.natsu.lightbox.service.async.AsyncTaskEnqueuer;
import com.natsu.lightbox.service.demo.DemoAccessPolicy;
import com.natsu.lightbox.service.search.vector.VectorSearchService;
import com.natsu.lightbox.service.storage.ResourceManifestStore;
import com.natsu.lightbox.vo.NoteConflictResponse;
import com.natsu.lightbox.vo.NoteDetailResponse;
import com.natsu.lightbox.vo.NoteShareResponse;
import com.natsu.lightbox.vo.TagResponse;
import java.time.LocalDateTime;
import java.util.List;
import java.util.function.Supplier;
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
class NoteServiceTest {

    @BeforeAll
    static void initTableInfo() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), NoteEntity.class);
    }

    @Mock
    private NoteMapper noteMapper;

    @Mock
    private NoteTagMapper noteTagMapper;

    @Mock
    private TagService tagService;

    @Mock
    private NoteRevisionService noteRevisionService;

    @Mock
    private NoteLinkService noteLinkService;

    @Mock
    private NoteShareService noteShareService;

    @Mock
    private NoteCacheService cacheService;

    @Mock
    private AsyncTaskEnqueuer asyncTaskEnqueuer;

    @Mock
    private DemoAccessPolicy demoAccessPolicy;

    @Mock
    private ResourceManifestStore resourceManifests;

    @Mock
    private VectorSearchService vectorSearchService;

    @Mock
    private NoteConflictSnapshotReader conflictSnapshotReader;

    @Mock
    private ImageService imageService;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private NoteService noteService;

    @BeforeEach
    void setUp() {
        NoteMutationSideEffects mutationSideEffects = new NoteMutationSideEffects(
                asyncTaskEnqueuer,
                new AfterCommitExecutor(),
                cacheService,
                demoAccessPolicy,
                resourceManifests,
                vectorSearchService);
        noteService = new NoteService(
                noteMapper,
                noteTagMapper,
                tagService,
                noteRevisionService,
                noteLinkService,
                noteShareService,
                cacheService,
                mutationSideEffects,
                conflictSnapshotReader,
                imageService,
                objectMapper);
        lenient()
                .when(cacheService.getOrLoadNoteList(any(), anyString(), any(), any(), any()))
                .thenAnswer(invocation -> {
                    Supplier<?> loader = invocation.getArgument(4);
                    return loader.get();
                });
        lenient().when(cacheService.getOrLoadNoteTreeJson(any(), any())).thenAnswer(invocation -> {
            Supplier<?> loader = invocation.getArgument(1);
            return loader.get();
        });
        lenient().when(noteMapper.updateById(any(NoteEntity.class))).thenReturn(1);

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
    void agentSnapshotAccessCheckShouldSelectOnlyOwnedActiveIdWithoutLoadingContent() {
        NoteEntity note = new NoteEntity();
        note.setId(101L);
        when(noteMapper.selectOne(any())).thenReturn(note);
        noteService.requireActiveNoteAccess(101L);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<NoteEntity>> query =
                ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper.class);
        verify(noteMapper).selectOne(query.capture());
        assertThat(query.getValue().getSqlSelect()).isEqualTo("id");
        assertThat(query.getValue().getSqlSegment()).contains("id =", "user_id =", "deleted_at IS NULL");
        assertThat(query.getValue().getParamNameValuePairs().values()).contains(101L, 1L);
        org.mockito.Mockito.verifyNoInteractions(tagService, noteShareService);
    }

    @Test
    void agentSnapshotAccessCheckShouldRejectMissingOrInaccessibleId() {
        when(noteMapper.selectOne(any())).thenReturn(null);
        assertThatThrownBy(() -> noteService.requireActiveNoteAccess(101L))
                .isInstanceOf(com.natsu.lightbox.common.exception.BusinessException.class)
                .hasMessageContaining("Note does not exist");
    }

    @Test
    void createNoteShouldPersistAndEnqueueAiPipeline() {
        when(noteMapper.insert(any(NoteEntity.class))).thenAnswer(invocation -> {
            NoteEntity note = invocation.getArgument(0);
            note.setId(100L);
            return 1;
        });

        CreateNoteRequest request = new CreateNoteRequest();
        request.setTitle("Spring Boot Search");
        request.setContentMd("# ES\ncontent");
        request.setPinned(true);
        request.setTagIds(List.of(11L, 12L));

        Long noteId = noteService.createNote(request);

        assertThat(noteId).isEqualTo(100L);
        verify(tagService).replaceNoteTags(100L, 1L, List.of(11L, 12L));
        ArgumentCaptor<NoteEntity> createdNoteCaptor = ArgumentCaptor.forClass(NoteEntity.class);
        verify(asyncTaskEnqueuer).enqueueNoteAiTasks(createdNoteCaptor.capture());
        assertThat(createdNoteCaptor.getValue().getId()).isEqualTo(100L);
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
        noteEntity.setSortOrder(0);
        noteEntity.setPinned(true);
        noteEntity.setVersion(1L);
        noteEntity.setUpdatedAt(LocalDateTime.of(2026, 7, 6, 11, 0));
        when(noteMapper.selectOne(any())).thenReturn(noteEntity);

        UpdateNoteRequest request = new UpdateNoteRequest();
        request.setTitle("Spring Boot Search");
        request.setContentMd("# ES\ncontent");
        request.setExpectedVersion(1L);

        noteService.updateNote(100L, request);

        verify(noteRevisionService, never()).saveSnapshot(any(NoteEntity.class));
        verify(noteRevisionService, never()).saveSnapshotIfChanged(any(), any(), any(), any(), any(), any(), any());
        verify(noteMapper, never()).updateById(any(NoteEntity.class));
        verify(asyncTaskEnqueuer, never()).enqueueNoteAiTasks(any());
    }

    @Test
    void updateNoteShouldThrowConflictWhenExpectedVersionDoesNotMatch() {
        NoteEntity noteEntity = buildExistingNote();
        noteEntity.setVersion(2L);
        when(noteMapper.selectOne(any())).thenReturn(noteEntity);
        when(conflictSnapshotReader.read(eq(100L), eq(1L)))
                .thenReturn(NoteConflictResponse.builder()
                        .version(5L)
                        .updatedAt(LocalDateTime.now())
                        .build());

        UpdateNoteRequest request = new UpdateNoteRequest();
        request.setTitle("Conflicting update");
        request.setContentMd("# new content");
        request.setExpectedVersion(1L);

        var conflict = org.junit.jupiter.api.Assertions.assertThrows(
                com.natsu.lightbox.common.exception.BusinessException.class,
                () -> noteService.updateNote(100L, request));
        assertThat(conflict.getData()).isInstanceOf(NoteConflictResponse.class);
        assertThat(((NoteConflictResponse) conflict.getData()).getVersion()).isEqualTo(5L);
        verify(noteRevisionService, never()).saveSnapshotIfChanged(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void updateNoteShouldThrowConflictWhenUpdateRowsIsZero() {
        NoteEntity noteEntity = buildExistingNote();
        noteEntity.setVersion(1L);
        when(noteMapper.selectOne(any())).thenReturn(noteEntity);
        when(noteMapper.updateById(any(NoteEntity.class))).thenReturn(0);
        when(conflictSnapshotReader.read(eq(100L), eq(1L)))
                .thenReturn(NoteConflictResponse.builder()
                        .version(4L)
                        .updatedAt(LocalDateTime.now())
                        .build());

        UpdateNoteRequest request = new UpdateNoteRequest();
        request.setTitle("Concurrent update title");
        request.setContentMd("# new content");
        request.setExpectedVersion(1L);

        var conflict = org.junit.jupiter.api.Assertions.assertThrows(
                com.natsu.lightbox.common.exception.BusinessException.class,
                () -> noteService.updateNote(100L, request));
        assertThat(((NoteConflictResponse) conflict.getData()).getVersion()).isEqualTo(4L);
        // Snapshot must only be written after the CAS succeeds, otherwise racing
        // transactions collide on the revision unique key before the 409 surfaces.
        verify(noteRevisionService, never()).saveSnapshotIfChanged(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void updateNoteShouldSnapshotPreUpdateStateAfterCasSucceeds() {
        NoteEntity noteEntity = buildExistingNote();
        noteEntity.setVersion(1L);
        when(noteMapper.selectOne(any())).thenReturn(noteEntity);

        UpdateNoteRequest request = new UpdateNoteRequest();
        request.setTitle("Updated title");
        request.setContentMd("# new content");
        request.setExpectedVersion(1L);

        noteService.updateNote(100L, request);

        ArgumentCaptor<NoteEntity> snapshotCaptor = ArgumentCaptor.forClass(NoteEntity.class);
        verify(noteRevisionService)
                .saveSnapshotIfChanged(
                        snapshotCaptor.capture(), eq("Updated title"), eq("# new content"), any(), any(), any(), any());
        assertThat(snapshotCaptor.getValue().getTitle()).isEqualTo("Spring Boot Search");
        assertThat(snapshotCaptor.getValue().getContentMd()).isEqualTo("# ES\ncontent");
    }

    @Test
    void deleteNoteShouldThrowConflictWhenConcurrentlyModified() {
        NoteEntity noteEntity = buildExistingNote();
        when(noteMapper.selectOne(any())).thenReturn(noteEntity);
        when(noteMapper.updateById(any(NoteEntity.class))).thenReturn(0);
        when(conflictSnapshotReader.read(eq(100L), eq(1L)))
                .thenReturn(NoteConflictResponse.builder().version(4L).build());

        var conflict = org.junit.jupiter.api.Assertions.assertThrows(
                com.natsu.lightbox.common.exception.BusinessException.class, () -> noteService.deleteNote(100L));
        assertThat(conflict.getData()).isInstanceOf(NoteConflictResponse.class);
        verify(noteShareService, never()).disableShare(any(), any());
    }

    @Test
    void updateMetaShouldPinWithoutBumpingTheContentVersion() {
        NoteEntity noteEntity = buildExistingNote();
        noteEntity.setPinned(false);
        when(noteMapper.selectOne(any())).thenReturn(noteEntity);

        UpdateNoteMetaRequest request = new UpdateNoteMetaRequest();
        request.setPinned(true);
        noteService.updateMeta(100L, request);

        verify(noteMapper).update(isNull(), any());
        verify(noteMapper, never()).updateById(any(NoteEntity.class));
        verify(noteRevisionService, never()).saveSnapshotIfChanged(any(), any(), any(), any(), any(), any(), any());
        verify(asyncTaskEnqueuer, never()).enqueueNoteAiTasks(any());
    }

    @Test
    void updateMetaShouldSkipTheWriteWhenNothingChanges() {
        NoteEntity noteEntity = buildExistingNote();
        when(noteMapper.selectOne(any())).thenReturn(noteEntity);

        UpdateNoteMetaRequest request = new UpdateNoteMetaRequest();
        request.setPinned(true);
        noteService.updateMeta(100L, request);
        noteService.updateMeta(100L, new UpdateNoteMetaRequest());

        verify(noteMapper, never()).update(any(), any());
    }

    @Test
    void updateMetaShouldPersistPageAppearanceWithoutBumpingTheContentVersion() {
        NoteEntity noteEntity = buildExistingNote();
        when(noteMapper.selectOne(any())).thenReturn(noteEntity);

        UpdateNoteMetaRequest request = new UpdateNoteMetaRequest();
        request.setIcon("📄");
        request.setCover("sage");
        noteService.updateMeta(100L, request);

        verify(noteMapper).update(isNull(), any());
        verify(noteMapper, never()).updateById(any(NoteEntity.class));
        verify(noteRevisionService, never()).saveSnapshotIfChanged(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void updateMetaShouldRejectArbitraryCoverCss() {
        NoteEntity noteEntity = buildExistingNote();
        when(noteMapper.selectOne(any())).thenReturn(noteEntity);

        UpdateNoteMetaRequest request = new UpdateNoteMetaRequest();
        request.setCover("url(https://example.com/tracker.png)");

        assertThatThrownBy(() -> noteService.updateMeta(100L, request))
                .isInstanceOf(com.natsu.lightbox.common.exception.BusinessException.class);
        verify(noteMapper, never()).update(any(), any());
    }

    @Test
    void exportMarkdownShouldWriteFrontmatterAndKeepTheBody() {
        NoteEntity noteEntity = buildExistingNote();
        noteEntity.setIcon("📄");
        when(noteMapper.selectOne(any())).thenReturn(noteEntity);
        when(tagService.listTagsByNoteId(100L))
                .thenReturn(List.of(TagResponse.builder().id(1L).name("Java").build()));

        NoteService.NoteExport export = noteService.exportMarkdown(100L);

        assertThat(export.fileName()).isEqualTo("Spring Boot Search.md");
        assertThat(export.content())
                .startsWith("---\ntitle: \"Spring Boot Search\"\nicon: \"📄\"\n")
                .contains("tags:\n  - \"Java\"\n")
                .endsWith("---\n\n# ES\ncontent\n");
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
    void getNoteDetailShouldExposeCurrentSummaryWithoutStaleDetailCache() {
        NoteEntity current = buildExistingNote();
        current.setSummary("Fresh summary");
        when(noteMapper.selectOne(any())).thenReturn(current);
        NoteDetailResponse response = noteService.getNoteDetail(100L);
        assertThat(response.getSummary()).isEqualTo("Fresh summary");
        assertThat(response.getSummaryStale()).isTrue();
        verify(cacheService, never()).getOrLoadNoteList(any(), any(), any(), any(), any());
    }

    @Test
    void getNoteDetailShouldEmbedShareStateSoTheClientNeedsOneRequest() {
        NoteEntity current = buildExistingNote();
        when(noteMapper.selectOne(any())).thenReturn(current);
        when(noteShareService.findShare(100L, 1L))
                .thenReturn(NoteShareResponse.builder()
                        .noteId(100L)
                        .enabled(true)
                        .token("share-token")
                        .build());

        NoteDetailResponse response = noteService.getNoteDetail(100L);

        assertThat(response.getShare()).isNotNull();
        assertThat(response.getShare().getEnabled()).isTrue();
        assertThat(response.getShare().getToken()).isEqualTo("share-token");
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
        verify(noteTagMapper, never()).delete(any());
        verify(noteRevisionService, never()).deleteByNoteId(any());
        verify(noteMapper, never()).deleteById(any(Long.class));
    }

    @Test
    void restoreNoteShouldClearDeletedAtAndEnqueueAiPipeline() {
        NoteEntity noteEntity = buildExistingNote();
        noteEntity.setDeletedAt(LocalDateTime.now().minusMinutes(1));
        when(noteMapper.selectOne(any())).thenReturn(noteEntity);

        noteService.restoreNote(100L);

        verify(noteMapper).update(isNull(), any());
        verify(noteMapper, never()).updateById(any(NoteEntity.class));
        assertThat(noteEntity.getDeletedAt()).isNull();
        verify(asyncTaskEnqueuer).enqueueNoteAiTasks(noteEntity);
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
        when(noteRevisionService.findRevisionContents(100L)).thenReturn(List.of());
        when(imageService.extractImageObjectKeys(any())).thenReturn(new java.util.LinkedHashSet<>());

        noteService.purgeNote(100L);

        verify(noteShareService).disableShare(100L, 1L);
        verify(noteTagMapper).delete(any());
        verify(noteRevisionService).deleteByNoteId(100L);
        verify(noteMapper).deleteById(100L);
    }

    @Test
    void purgeNoteShouldCleanOrphanImagesAndKeepSharedOnes() {
        when(noteMapper.selectOne(any())).thenReturn(buildExistingNote());
        when(noteRevisionService.findRevisionContents(100L)).thenReturn(List.of());
        when(imageService.extractImageObjectKeys(any()))
                .thenReturn(new java.util.LinkedHashSet<>(List.of("note-images/1/a.png", "note-images/1/b.png")));
        com.natsu.lightbox.mapper.ImageReferenceCount shared = new com.natsu.lightbox.mapper.ImageReferenceCount();
        shared.setObjectKey("note-images/1/a.png");
        shared.setRefCount(2);
        com.natsu.lightbox.mapper.ImageReferenceCount orphan = new com.natsu.lightbox.mapper.ImageReferenceCount();
        orphan.setObjectKey("note-images/1/b.png");
        orphan.setRefCount(0);
        when(noteMapper.countOtherImageReferencesBatch(eq(1L), eq(100L), any())).thenReturn(List.of(shared, orphan));

        when(imageService.ownedDeletableKeys(eq(1L), any()))
                .thenAnswer(invocation -> List.copyOf(invocation.getArgument(1)));

        noteService.purgeNote(100L);

        // Deletion is queued as a durable resource manifest, executed after commit.
        @SuppressWarnings("unchecked")
        ArgumentCaptor<java.util.Collection<String>> cleanupCaptor =
                ArgumentCaptor.forClass(java.util.Collection.class);
        verify(resourceManifests).queue(eq(1L), cleanupCaptor.capture());
        assertThat(cleanupCaptor.getValue()).containsExactly("note-images/1/b.png");
        verify(noteMapper).deleteById(100L);
    }

    @Test
    void moveNoteShouldRenumberSiblingsWithGapsAndLeaveTheVersionAlone() {
        NoteEntity moved = buildExistingNote();
        moved.setId(11L);
        moved.setParentId(null);
        moved.setSortOrder(50);
        NoteEntity sibling = buildExistingNote();
        sibling.setId(12L);
        sibling.setParentId(null);
        sibling.setSortOrder(0);
        when(noteMapper.selectOne(any())).thenReturn(moved);
        when(noteMapper.selectList(any())).thenReturn(List.of(sibling));
        MoveNoteRequest request = new MoveNoteRequest();
        request.setBeforeId(12L);

        noteService.moveNote(11L, request);

        // Gap sorting rewrites both rows: the moved page lands on 0 and the
        // sibling moves to 100, leaving room for more drags.
        verify(noteMapper, org.mockito.Mockito.times(2))
                .update(isNull(), any(com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper.class));
        verify(cacheService).evictNoteLists(1L);
        verify(noteMapper, never()).updateById(any(NoteEntity.class));
    }

    @Test
    void moveNoteShouldUseAnExistingGapWithoutRewritingSiblings() {
        NoteEntity moved = buildExistingNote();
        moved.setId(11L);
        moved.setSortOrder(200);
        NoteEntity first = buildExistingNote();
        first.setId(12L);
        first.setSortOrder(0);
        NoteEntity second = buildExistingNote();
        second.setId(13L);
        second.setSortOrder(100);
        when(noteMapper.selectOne(any())).thenReturn(moved);
        when(noteMapper.selectList(any())).thenReturn(List.of(first, second));
        MoveNoteRequest request = new MoveNoteRequest();
        request.setBeforeId(13L);

        noteService.moveNote(11L, request);

        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<NoteEntity>> update =
                ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper.class);
        verify(noteMapper).update(isNull(), update.capture());
        assertThat(update.getValue().getParamNameValuePairs().values()).contains(50);
        verify(cacheService).evictNoteLists(1L);
    }

    @Test
    void moveNoteShouldSkipAnUnchangedPosition() {
        NoteEntity moved = buildExistingNote();
        moved.setId(11L);
        moved.setSortOrder(25);
        NoteEntity first = buildExistingNote();
        first.setId(12L);
        first.setSortOrder(0);
        NoteEntity second = buildExistingNote();
        second.setId(13L);
        second.setSortOrder(100);
        when(noteMapper.selectOne(any())).thenReturn(moved);
        when(noteMapper.selectList(any())).thenReturn(List.of(first, second));
        MoveNoteRequest request = new MoveNoteRequest();
        request.setBeforeId(13L);

        noteService.moveNote(11L, request);

        verify(noteMapper, never()).update(isNull(), any());
        verify(cacheService, never()).evictNoteLists(any());
    }

    @Test
    void moveNoteShouldSkipAnUnchangedPositionEvenWithoutASortGap() {
        NoteEntity moved = buildExistingNote();
        moved.setId(11L);
        moved.setSortOrder(0);
        NoteEntity sibling = buildExistingNote();
        sibling.setId(12L);
        sibling.setSortOrder(0);
        when(noteMapper.selectOne(any())).thenReturn(moved);
        when(noteMapper.selectList(any())).thenReturn(List.of(sibling));
        MoveNoteRequest request = new MoveNoteRequest();
        request.setBeforeId(12L);

        noteService.moveNote(11L, request);

        verify(noteMapper, never()).update(isNull(), any());
        verify(cacheService, never()).evictNoteLists(any());
    }

    @Test
    void getNoteTreeShouldBuildNestedNodesAndCarryTags() throws Exception {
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
        when(tagService.listTags(1L))
                .thenReturn(List.of(
                        TagResponse.builder().id(7L).name("demo").color("#fff").build()));

        JsonNode root = objectMapper.readTree(noteService.getNoteTreeJson());

        // The endpoint sends this envelope verbatim, so the wrapper is part of
        // the contract the cache stores.
        assertThat(root.path("code").asInt()).isEqualTo(0);
        JsonNode nodes = root.path("data").path("nodes");
        assertThat(nodes).hasSize(1);
        assertThat(nodes.get(0).path("title").asText()).isEqualTo("Parent");
        assertThat(nodes.get(0).path("children").get(0).path("title").asText()).isEqualTo("Child");
        assertThat(root.path("data").path("tags").get(0).path("name").asText()).isEqualTo("demo");
    }

    private NoteEntity buildExistingNote() {
        NoteEntity noteEntity = new NoteEntity();
        noteEntity.setId(100L);
        noteEntity.setUserId(1L);
        noteEntity.setTitle("Spring Boot Search");
        noteEntity.setContentMd("# ES\ncontent");
        noteEntity.setContentPlain("ES content");
        noteEntity.setSortOrder(0);
        noteEntity.setPinned(true);
        noteEntity.setCreatedAt(LocalDateTime.of(2026, 7, 6, 10, 0));
        noteEntity.setUpdatedAt(LocalDateTime.of(2026, 7, 6, 11, 0));
        return noteEntity;
    }
}
