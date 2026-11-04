package com.natsu.lightbox.service.demo;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.entity.ResourceManifestEntity;
import com.natsu.lightbox.service.ImageService;
import com.natsu.lightbox.service.storage.*;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.util.*;

class DemoResourcesTest {
    @TempDir Path directory;
    private final ResourceManifestStore manifests = mock(ResourceManifestStore.class);

    @Test
    void releaseKeepsIndependentFilesAndClonesGetDifferentGenerations() throws Exception {
        var images =
                new ImageService(
                        new com.natsu.lightbox.service.storage.LocalObjectStorage(
                                new LocalStorageProperties(
                                        directory.toString(), "/api/public/files", "note-images", 1024)));
        var resources =
                new DemoResources(images, manifests, new ObjectMapper().findAndRegisterModules());
        String original = "note-images/1/source.png";
        Files.createDirectories(directory.resolve(original).getParent());
        Files.write(directory.resolve(original), new byte[] {1, 2});
        var snapshot =
                new DemoWorkspaceSnapshot(
                        1,
                        List.of(),
                        List.of(),
                        List.of(
                                new DemoWorkspaceSnapshot.NoteItem(
                                        "note-1",
                                        "Title",
                                        "![image](/api/public/files/" + original + ")",
                                        "",
                                        null,
                                        null,
                                        0,
                                        false,
                                        null,
                                        null,
                                        null,
                                        null,
                                        null)),
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of());
        when(manifests.stage(anyLong(), anyCollection())).thenReturn(new ResourceManifestEntity());
        var release = resources.prepare(snapshot, 1L, true);
        String releasedKey =
                images.extractImageObjectKeys(release.notes().get(0).contentMd()).iterator().next();
        assertThat(releasedKey).contains("/releases/");
        assertThat(directory.resolve(releasedKey)).exists();
        images.deleteOwnedObjects(1L, List.of(original, releasedKey));
        assertThat(directory.resolve(original)).doesNotExist();
        assertThat(directory.resolve(releasedKey)).exists();
        var first = resources.prepare(release, 2L, false);
        var second = resources.prepare(release, 2L, false);
        String firstKey =
                images.extractImageObjectKeys(first.notes().get(0).contentMd()).iterator().next();
        String secondKey =
                images.extractImageObjectKeys(second.notes().get(0).contentMd()).iterator().next();
        assertThat(firstKey).startsWith("note-images/2/workspaces/").isNotEqualTo(secondKey);
        images.deleteOwnedObjects(2L, List.of(firstKey));
        assertThat(directory.resolve(secondKey)).exists();
        var order = inOrder(manifests);
        order.verify(manifests).stage(eq(1L), anyCollection());
        order.verify(manifests).activate(any());
    }

    @Test
    void failedCopyLeavesStagingManifestForRecovery() {
        var images = mock(ImageService.class);
        when(images.imagePrefix()).thenReturn("note-images");
        when(images.extractImageObjectKeys(anyString()))
                .thenReturn(new LinkedHashSet<>(List.of("note-images/1/missing.png")));
        doThrow(new IllegalStateException("copy failed"))
                .when(images)
                .copyObjectStrict(anyString(), anyString());
        var snapshot =
                new DemoWorkspaceSnapshot(
                        1,
                        List.of(),
                        List.of(),
                        List.of(
                                new DemoWorkspaceSnapshot.NoteItem(
                                        "note-1",
                                        "Title",
                                        "![x](note-images/1/missing.png)",
                                        "",
                                        null,
                                        null,
                                        0,
                                        false,
                                        null,
                                        null,
                                        null,
                                        null,
                                        null)),
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of());
        assertThatThrownBy(
                        () ->
                                new DemoResources(images, manifests, new ObjectMapper())
                                        .prepare(snapshot, 2L, false))
                .isInstanceOf(IllegalStateException.class);
        verify(manifests).stage(eq(2L), anyCollection());
        verify(manifests, never()).activate(any());
    }
}
