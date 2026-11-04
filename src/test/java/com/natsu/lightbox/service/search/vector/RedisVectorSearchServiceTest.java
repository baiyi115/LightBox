package com.natsu.lightbox.service.search.vector;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.service.ai.EmbeddingClient;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.*;
import org.springframework.data.redis.core.script.RedisScript;

import java.util.*;

class RedisVectorSearchServiceTest {
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final EmbeddingClient embeddings = mock(EmbeddingClient.class);
    private final NoteMapper notes = mock(NoteMapper.class);
    private final ObjectMapper json = new ObjectMapper();

    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> values = mock(ValueOperations.class);

    @SuppressWarnings("unchecked")
    private final SetOperations<String, String> sets = mock(SetOperations.class);

    private RedisVectorSearchService service;
    private NoteEntity source;

    @BeforeEach
    void setup() {
        when(redis.opsForValue()).thenReturn(values);
        when(redis.opsForSet()).thenReturn(sets);
        when(embeddings.isAvailable()).thenReturn(true);
        when(embeddings.indexSignature()).thenReturn("model-a");
        source = note(100L, 1L);
        when(notes.selectById(100L)).thenReturn(source);
        service = new RedisVectorSearchService(redis, embeddings, json, notes);
    }

    private NoteEntity note(Long id, Long user) {
        var n = new NoteEntity();
        n.setId(id);
        n.setUserId(user);
        n.setVersion(4L);
        n.setTitle("Title");
        n.setContentPlain("Body");
        return n;
    }

    private void generate() {
        when(embeddings.embedBatch(anyList())).thenReturn(List.of(List.of(1f, 0f)));
        service.indexNote(1L, 100L, "Title", "Body");
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private String published() {
        ArgumentCaptor<String> payload = ArgumentCaptor.forClass(String.class);
        verify(redis)
                .execute(
                        any(RedisScript.class),
                        eq(
                                List.of(
                                        "lightbox:vec:snapshot:1:100:model-a",
                                        "lightbox:vec:user_notes:1")),
                        payload.capture(),
                        eq("4"),
                        eq("100"));
        return payload.getValue();
    }

    @Test
    void publishesCompleteSnapshotAtomicallyWithVersionAndModel() throws Exception {
        generate();
        var snapshot = json.readValue(published(), RedisVectorSearchService.Snapshot.class);
        assertThat(snapshot.version()).isEqualTo(4);
        assertThat(snapshot.model()).isEqualTo("model-a");
        assertThat(snapshot.chunks()).hasSize(1);
        verify(redis, never()).delete(anyString());
    }

    @Test
    void embeddingFailureNeverDeletesOrReplacesPreviousSnapshot() {
        when(embeddings.embedBatch(anyList())).thenThrow(new IllegalStateException("offline"));
        assertThatThrownBy(() -> service.indexNote(1L, 100L, "Title", "Body"))
                .isInstanceOf(IllegalStateException.class);
        verify(redis, never()).execute(any(RedisScript.class), anyList(), any(Object[].class));
        verify(redis, never()).delete(anyString());
    }

    @Test
    void sourceChangingDuringEmbeddingIsNotPublished() {
        when(embeddings.embedBatch(anyList()))
                .thenAnswer(
                        call -> {
                            source.setContentPlain("Changed");
                            return List.of(List.of(1f, 0f));
                        });
        service.indexNote(1L, 100L, "Title", "Body");
        verify(redis, never()).execute(any(RedisScript.class), anyList(), any(Object[].class));
    }

    @Test
    void partialEmbeddingResponseFailsInsteadOfPublishingIncompleteIndex() {
        when(embeddings.embedBatch(anyList())).thenReturn(List.of());
        assertThatThrownBy(() -> service.indexNote(1L, 100L, "Title", "Body"))
                .hasMessageContaining("missing vectors");
    }

    private void recall(String payload) {
        when(embeddings.embed("query")).thenReturn(List.of(1f, 0f));
        when(sets.members("lightbox:vec:user_notes:1")).thenReturn(Set.of("100"));
        when(values.multiGet(anyList())).thenReturn(List.of(payload));
        when(notes.selectBatchIds(Set.of(100L))).thenReturn(List.of(source));
    }

    @Test
    void recallChecksCurrentDatabaseContentAndOwnership() {
        generate();
        recall(published());
        assertThat(service.search(1L, "query", 5, 0.5)).hasSize(1);
        source.setContentPlain("edited");
        assertThat(service.search(1L, "query", 5, 0.5)).isEmpty();
        source.setContentPlain("Body");
        source.setUserId(2L);
        assertThat(service.search(1L, "query", 5, 0.5)).isEmpty();
        source.setUserId(1L);
        source.setDeletedAt(java.time.LocalDateTime.now());
        assertThat(service.search(1L, "query", 5, 0.5)).isEmpty();
    }

    @Test
    void changedEmbeddingModelNeverReusesOldSnapshot() {
        generate();
        recall(published());
        when(embeddings.indexSignature()).thenReturn("model-b");
        assertThat(service.search(1L, "query", 5, 0.5)).isEmpty();
    }

    @Test
    void statusChecksFingerprintAgainstCurrentNote() {
        generate();
        String payload = published();
        when(values.get(anyString())).thenReturn(payload);
        assertThat(service.isIndexed(source)).isTrue();
        source.setTitle("changed");
        assertThat(service.isIndexed(source)).isFalse();
    }

    @Test
    void snapshotsArePublishedWithoutATtl() {
        generate();
        ArgumentCaptor<RedisScript<Long>> script = ArgumentCaptor.forClass(RedisScript.class);
        verify(redis).execute(script.capture(), anyList(), any(), any(), any());
        assertThat(script.getValue().getScriptAsString()).doesNotContain("EX").doesNotContain("604800");
    }

    @Test
    void missingSnapshotDropsTheDanglingSetMemberAndSkipsTheBatchQuery() {
        when(embeddings.embed("query")).thenReturn(List.of(1f, 0f));
        when(sets.members("lightbox:vec:user_notes:1")).thenReturn(Set.of("100"));
        when(values.multiGet(anyList())).thenReturn(java.util.Collections.singletonList(null));

        assertThat(service.search(1L, "query", 5, 0.5)).isEmpty();

        verify(sets).remove("lightbox:vec:user_notes:1", "100");
        verify(notes, never()).selectBatchIds(anyCollection());
    }

    @Test
    void recallRechecksEverySnapshotWithOneBatchedSelect() {
        generate();
        recall(published());

        assertThat(service.search(1L, "query", 5, 0.5)).hasSize(1);
        verify(notes, times(1)).selectBatchIds(Set.of(100L));
    }

    @Test
    void availabilityUsesEffectiveEmbeddingConfiguration() {
        assertThat(service.isAvailable()).isTrue();
        when(embeddings.isAvailable()).thenReturn(false);
        assertThat(service.isAvailable()).isFalse();
    }
}
