package com.natsu.lightbox.service.async;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.entity.*;
import com.natsu.lightbox.mapper.*;
import com.natsu.lightbox.service.ImageService;

import org.junit.jupiter.api.*;

import java.util.List;

class ResourceCleanupHandlerTest {
    private final ResourceManifestMapper manifests = mock(ResourceManifestMapper.class);
    private final NoteMapper notes = mock(NoteMapper.class);
    private final ImageService images = mock(ImageService.class);
    private final ObjectMapper json = new ObjectMapper();
    private ResourceCleanupHandler handler;
    private AsyncTaskEntity task;
    private ResourceManifestEntity manifest;

    @BeforeEach
    void setup() {
        handler = new ResourceCleanupHandler(manifests, notes, images, json);
        task = AsyncTaskEntity.builder().id(1L).aggregateId(2L).userId(42L).build();
        manifest = new ResourceManifestEntity();
        manifest.setId(2L);
        manifest.setUserId(42L);
        manifest.setStatus("CLEANUP");
        manifest.setKind("OWNED");
        when(manifests.selectById(2L)).thenReturn(manifest);
        when(images.imagePrefix()).thenReturn("note-images");
    }

    @Test
    void cleanupOnlyDeletesUnreferencedOwnedObjectsAndPreservesRelease() throws Exception {
        String old = "note-images/42/old.png",
                live = "note-images/42/live.png",
                release = "note-images/42/releases/v1/x.png";
        manifest.setKeysJson(json.writeValueAsString(List.of(old, live, release)));
        when(notes.countOtherImageReferences(42L, -1L, live)).thenReturn(1L);
        handler.handle(task);
        verify(images).deleteObjectStrict(old);
        verify(images, never()).deleteObjectStrict(live);
        verify(images, never()).deleteObjectStrict(release);
        assertThat(manifest.getStatus()).isEqualTo("DELETED");
        verify(manifests).updateById(manifest);
    }

    @Test
    void storageFailurePropagatesSoOutboxRetriesTheSameManifest() throws Exception {
        manifest.setKeysJson(json.writeValueAsString(List.of("note-images/42/old.png")));
        doThrow(new IllegalStateException("storage offline"))
                .when(images)
                .deleteObjectStrict(anyString());
        assertThatThrownBy(() -> handler.handle(task)).isInstanceOf(IllegalStateException.class);
        assertThat(manifest.getStatus()).isEqualTo("CLEANUP");
        verify(manifests, never()).updateById(any(ResourceManifestEntity.class));
    }

    @Test
    void foreignObjectCannotBeDeletedEvenIfManifestIsCorrupted() throws Exception {
        manifest.setKeysJson(json.writeValueAsString(List.of("note-images/99/foreign.png")));
        assertThatThrownBy(() -> handler.handle(task)).isInstanceOf(IllegalStateException.class);
        verify(images, never()).deleteObjectStrict(anyString());
    }
}
