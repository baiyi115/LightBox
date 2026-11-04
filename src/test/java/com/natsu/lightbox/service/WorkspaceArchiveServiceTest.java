package com.natsu.lightbox.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.dto.*;
import com.natsu.lightbox.entity.*;
import com.natsu.lightbox.mapper.*;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.service.demo.DemoAccessPolicy;
import com.natsu.lightbox.service.storage.*;
import com.natsu.lightbox.vo.*;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

class WorkspaceArchiveServiceTest {
    @TempDir Path directory;
    private final ObjectMapper json = new ObjectMapper();
    private final NoteMapper notes = mock(NoteMapper.class);
    private final FolderMapper folders = mock(FolderMapper.class);
    private final TagMapper tags = mock(TagMapper.class);
    private final NoteTagMapper links = mock(NoteTagMapper.class);
    private final NoteService noteService = mock(NoteService.class);
    private final FolderService folderService = mock(FolderService.class);
    private final TagService tagService = mock(TagService.class);
    private final ResourceManifestStore manifests = mock(ResourceManifestStore.class);
    private final DemoAccessPolicy policy = mock(DemoAccessPolicy.class);
    private ImageService images;
    private WorkspaceArchiveService archives;

    @BeforeEach
    void setup() {
        images =
                new ImageService(
                        new com.natsu.lightbox.service.storage.LocalObjectStorage(
                                new LocalStorageProperties(
                                        directory.toString(),
                                        "/api/public/files",
                                        "note-images",
                                        5 * 1024 * 1024)));
        archives =
                new WorkspaceArchiveService(
                        notes,
                        folders,
                        tags,
                        links,
                        noteService,
                        folderService,
                        tagService,
                        images,
                        manifests,
                        policy,
                        json);
    }

    private MockMultipartFile zip(Map<String, byte[]> entries) throws Exception {
        var output = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(output)) {
            for (var entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        return new MockMultipartFile(
                "file", "archive.zip", "application/zip", output.toByteArray());
    }

    @Test
    void exportedWorkspaceImportsWithNewOwnershipAndFolderTagImageMappings() throws Exception {
        String image = "note-images/1/aa/picture.png";
        var png = new ByteArrayOutputStream();
        javax.imageio.ImageIO.write(
                new java.awt.image.BufferedImage(1, 1, java.awt.image.BufferedImage.TYPE_INT_RGB),
                "png",
                png);
        byte[] pixels = png.toByteArray();
        Files.createDirectories(directory.resolve(image).getParent());
        Files.write(directory.resolve(image), pixels);
        var source = new NoteEntity();
        source.setId(10L);
        source.setUserId(1L);
        source.setTitle("My note");
        source.setFolderId(20L);
        source.setParentId(999L); // A trashed parent is outside the portable archive.
        source.setContentMd("![image](/api/public/files/" + image + ") [self](/notes/10)");
        var folder = new FolderEntity();
        folder.setId(20L);
        folder.setName("Projects");
        var tag = new TagEntity();
        tag.setId(30L);
        tag.setName("Java");
        var link = new NoteTagEntity();
        link.setNoteId(10L);
        link.setTagId(30L);
        when(notes.selectList(any())).thenReturn(List.of(source));
        when(folders.selectList(any())).thenReturn(List.of(folder));
        when(tags.selectList(any())).thenReturn(List.of(tag));
        when(links.selectList(any())).thenReturn(List.of(link));
        when(folderService.createFolder(any())).thenReturn(77L);
        when(tagService.createTag(any())).thenReturn(88L);
        when(tagService.listTags()).thenReturn(List.of());
        when(noteService.createNote(any())).thenReturn(99L);
        when(noteService.getFreshNoteDetail(99L))
                .thenReturn(NoteDetailResponse.builder().id(99L).version(1L).build());
        when(manifests.stage(eq(2L), anyCollection())).thenReturn(new ResourceManifestEntity());
        try (var identity = mockStatic(SecurityUtils.class)) {
            identity.when(SecurityUtils::getCurrentUserId).thenReturn(1L);
            byte[] exported = archives.exportWorkspace();
            identity.when(SecurityUtils::getCurrentUserId).thenReturn(2L);
            var result =
                    archives.importWorkspace(
                            new MockMultipartFile(
                                    "file", "workspace.zip", "application/zip", exported));
            assertThat(result.notes()).containsEntry("10", 99L);
            assertThat(result.images()).isEqualTo(1);
        }
        var request = ArgumentCaptor.forClass(CreateNoteRequest.class);
        verify(noteService).createNote(request.capture());
        assertThat(request.getValue().getParentId()).isNull();
        assertThat(request.getValue().getFolderId()).isEqualTo(77L);
        assertThat(request.getValue().getTagIds()).containsExactly(88L);
        assertThat(request.getValue().getContentMd())
                .contains("note-images/2/imports/")
                .doesNotContain(image);
        var updated = ArgumentCaptor.forClass(UpdateNoteRequest.class);
        verify(noteService).updateNote(eq(99L), updated.capture());
        assertThat(updated.getValue().getContentMd()).contains("[self](/notes/99)");
        verify(manifests).activate(any());
        try (var walk = Files.walk(directory.resolve("note-images/2"))) {
            Path stored = walk.filter(Files::isRegularFile).findFirst().orElseThrow();
            assertThat(Files.readAllBytes(stored)).isEqualTo(pixels);
        }
    }

    @Test
    void rejectsUnsafeZipNamesBeforeAnyWrites() throws Exception {
        for (String name :
                List.of(
                        "../escape.md",
                        "/absolute.md",
                        "C:/drive.md",
                        "nested/../../escape.md",
                        "nested\\escape.md")) {
            var file = zip(Map.of(name, "text".getBytes()));
            assertThatThrownBy(() -> archives.importWorkspace(file))
                    .isInstanceOf(BusinessException.class);
        }
        verifyNoInteractions(noteService, folderService, tagService, manifests);
    }

    @Test
    void rejectsCyclicHierarchyBeforeStagingFilesOrCreatingRows() throws Exception {
        var archive =
                new WorkspaceArchiveService.Archive(
                        1,
                        List.of(
                                new WorkspaceArchiveService.Folder("a", "A", "b", 0),
                                new WorkspaceArchiveService.Folder("b", "B", "a", 0)),
                        List.of(),
                        List.of(),
                        Map.of());
        var file = zip(Map.of("manifest.json", json.writeValueAsBytes(archive)));
        assertThatThrownBy(() -> archives.importWorkspace(file))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("循环");
        verifyNoInteractions(manifests, noteService, folderService);
    }

    @Test
    void rejectsNullManifestObjectsAsBadRequest() throws Exception {
        var file =
                zip(
                        Map.of(
                                "manifest.json",
                                "{\"archiveVersion\":1,\"folders\":[null],\"tags\":[],\"notes\":[],\"assets\":{}}"
                                        .getBytes()));
        assertThatThrownBy(() -> archives.importWorkspace(file))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void rejectsCompressedPayloadAboveExpandedLimit() throws Exception {
        var file = zip(Map.of("large.md", new byte[32 * 1024 * 1024 + 1]));
        assertThat(file.getSize()).isLessThan(100000);
        assertThatThrownBy(() -> archives.importWorkspace(file))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("32MB");
        verifyNoInteractions(noteService, manifests);
    }

    @Test
    void markdownImportPreservesFilenameAsTitle() {
        when(tagService.listTags()).thenReturn(List.of());
        when(noteService.createNote(any())).thenReturn(42L);
        archives.importWorkspace(
                new MockMultipartFile(
                        "file", "Architecture.md", "text/markdown", "# Text".getBytes()));
        var request = ArgumentCaptor.forClass(CreateNoteRequest.class);
        verify(noteService).createNote(request.capture());
        assertThat(request.getValue().getTitle()).isEqualTo("Architecture");
    }

    @Test
    void linkRemappingDoesNotMatchPartialIdsOrExternalUrls() {
        String content = "[a](/notes/10) [b](/notes/100) [c](https://example.com/notes/10)";
        assertThat(WorkspaceArchiveService.remapNoteLinks(content, Map.of("10", 99L)))
                .isEqualTo("[a](/notes/99) [b](/notes/100) [c](https://example.com/notes/10)");
    }
}
