package com.natsu.lightbox.service.search.vector;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.common.ContentFingerprint;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.service.ai.EmbeddingClient;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * Vector snapshots live in Redis keyed by note and embedding model. They carry no
 * TTL: a snapshot is replaced by the next index task and removed when the note is
 * purged, so an idle workspace keeps its index instead of silently losing recall
 * every week.
 */
@Slf4j
@Service
public class RedisVectorSearchService implements VectorSearchService {

    private static final String USERS = "lightbox:vec:user_notes:";

    /** Publish only if the stored snapshot is not newer than the one being written. */
    private static final DefaultRedisScript<Long> PUBLISH = new DefaultRedisScript<>(
            """
        local old = redis.call('GET', KEYS[1])
        if old and tonumber(cjson.decode(old).version) > tonumber(ARGV[2]) then return 0 end
        redis.call('SET', KEYS[1], ARGV[1])
        redis.call('SADD', KEYS[2], ARGV[3])
        return 1
        """,
            Long.class);

    private final StringRedisTemplate redis;
    private final EmbeddingClient embeddings;
    private final ObjectMapper json;
    private final NoteMapper notes;
    private final TextChunker chunker = new TextChunker(300, 40);

    public record Chunk(int index, String text, List<Float> vector) {}

    public record Snapshot(long version, String fingerprint, String model, String title, List<Chunk> chunks) {}

    public RedisVectorSearchService(
            StringRedisTemplate redis, EmbeddingClient embeddings, ObjectMapper json, NoteMapper notes) {
        this.redis = redis;
        this.embeddings = embeddings;
        this.json = json;
        this.notes = notes;
    }

    @Override
    public boolean isAvailable() {
        return embeddings.isAvailable();
    }

    private String key(Long user, Long note, String model) {
        return "lightbox:vec:snapshot:" + user + ":" + note + ":" + model;
    }

    private boolean matches(NoteEntity note, Long user, String fingerprint) {
        return note != null
                && user.equals(note.getUserId())
                && note.getDeletedAt() == null
                && fingerprint.equals(ContentFingerprint.of(note));
    }

    @Override
    public void indexNote(Long user, Long note, String title, String content) {
        if (user == null || note == null || !isAvailable()) return;
        String model = embeddings.indexSignature();
        String fingerprint = ContentFingerprint.of(title, content);
        // The task payload may be older than the row: only index what the database holds now.
        NoteEntity source = notes.selectById(note);
        if (!matches(source, user, fingerprint)) return;
        long version = Objects.requireNonNullElse(source.getVersion(), 0L);
        List<TextChunker.Chunk> parts =
                chunker.split(Objects.toString(title, "") + "\n\n" + Objects.toString(content, ""));
        List<List<Float>> vectors = parts.isEmpty()
                ? List.of()
                : embeddings.embedBatch(
                        parts.stream().map(TextChunker.Chunk::text).toList());
        if (vectors.size() != parts.size()
                || vectors.stream()
                        .anyMatch(v -> v == null
                                || v.isEmpty()
                                || v.stream().anyMatch(value -> value == null || !Float.isFinite(value)))
                || (!vectors.isEmpty()
                        && vectors.stream()
                                .anyMatch(v -> v.size() != vectors.get(0).size()))) {
            throw new IllegalStateException("Embedding returned missing vectors");
        }
        if (!Objects.equals(model, embeddings.indexSignature())) {
            throw new IllegalStateException("Embedding configuration changed; retry required");
        }
        // Embedding is slow; a save during it makes this snapshot stale before it is written.
        NoteEntity beforePublish = notes.selectById(note);
        if (!matches(beforePublish, user, fingerprint)) return;
        List<Chunk> chunks = new ArrayList<>();
        for (int i = 0; i < parts.size(); i++) {
            chunks.add(new Chunk(parts.get(i).index(), parts.get(i).text(), vectors.get(i)));
        }
        try {
            Snapshot snapshot = new Snapshot(version, fingerprint, model, title, chunks);
            redis.execute(
                    PUBLISH,
                    List.of(key(user, note, model), USERS + user),
                    json.writeValueAsString(snapshot),
                    String.valueOf(version),
                    String.valueOf(note));
        } catch (Exception ex) {
            throw new IllegalStateException("Vector index publication failed", ex);
        }
    }

    @Override
    public void deleteNote(Long user, Long note) {
        if (user == null || note == null) return;
        redis.delete(key(user, note, embeddings.indexSignature()));
        redis.opsForSet().remove(USERS + user, String.valueOf(note));
    }

    @Override
    public boolean isIndexed(NoteEntity note) {
        try {
            String model = embeddings.indexSignature();
            String raw = redis.opsForValue().get(key(note.getUserId(), note.getId(), model));
            if (raw == null) return false;
            Snapshot index = json.readValue(raw, Snapshot.class);
            return model.equals(index.model()) && matches(note, note.getUserId(), index.fingerprint());
        } catch (Exception ex) {
            return false;
        }
    }

    @Override
    public List<VectorSearchResult> search(Long user, String query, int limit, double minScore) {
        if (user == null || !StringUtils.hasText(query) || !isAvailable()) return List.of();
        try {
            String model = embeddings.indexSignature();
            List<Float> vector = embeddings.embed(query);
            if (vector.isEmpty()) return List.of();
            Set<String> ids = redis.opsForSet().members(USERS + user);
            if (ids == null || ids.isEmpty()) return List.of();

            List<Long> noteIds = new ArrayList<>(ids.size());
            List<String> stale = new ArrayList<>();
            for (String id : ids) {
                try {
                    noteIds.add(Long.valueOf(id));
                } catch (NumberFormatException ex) {
                    stale.add(id);
                }
            }
            if (!noteIds.isEmpty()) {
                Map<Long, Snapshot> snapshots = loadSnapshots(user, model, noteIds, stale);
                prune(user, stale);
                List<VectorSearchResult> results = score(snapshots, user, vector, minScore);
                results.sort(
                        Comparator.comparingDouble(VectorSearchResult::getScore).reversed());
                return results.stream().limit(limit).toList();
            }
            prune(user, stale);
            return List.of();
        } catch (Exception ex) {
            log.warn("Vector recall unavailable", ex);
            return List.of();
        }
    }

    /** One MGET for the snapshots, then one batched SELECT to re-check them against the rows. */
    private Map<Long, Snapshot> loadSnapshots(Long user, String model, List<Long> noteIds, List<String> stale) {
        List<String> payloads = redis.opsForValue()
                .multiGet(noteIds.stream().map(id -> key(user, id, model)).toList());
        if (payloads == null) return Map.of();
        Map<Long, Snapshot> snapshots = new LinkedHashMap<>();
        for (int i = 0; i < payloads.size(); i++) {
            Long noteId = noteIds.get(i);
            String payload = payloads.get(i);
            if (payload == null) {
                stale.add(String.valueOf(noteId));
                continue;
            }
            try {
                Snapshot snapshot = json.readValue(payload, Snapshot.class);
                if (snapshot != null && model.equals(snapshot.model())) {
                    snapshots.put(noteId, snapshot);
                }
            } catch (Exception ex) {
                log.warn("Discarding unreadable vector snapshot for note {}", noteId, ex);
            }
        }
        return snapshots;
    }

    private List<VectorSearchResult> score(
            Map<Long, Snapshot> snapshots, Long user, List<Float> vector, double minScore) {
        if (snapshots.isEmpty()) return new ArrayList<>();
        Map<Long, NoteEntity> current = notes.selectBatchIds(snapshots.keySet()).stream()
                .collect(Collectors.toMap(NoteEntity::getId, Function.identity()));
        List<VectorSearchResult> results = new ArrayList<>();
        for (Map.Entry<Long, Snapshot> entry : snapshots.entrySet()) {
            Snapshot snapshot = entry.getValue();
            if (!matches(current.get(entry.getKey()), user, snapshot.fingerprint())) continue;
            for (Chunk chunk : snapshot.chunks()) {
                double score = VectorMath.cosineSimilarity(vector, chunk.vector());
                if (score >= minScore) {
                    results.add(VectorSearchResult.builder()
                            .noteId(entry.getKey())
                            .chunkIndex(chunk.index())
                            .title(snapshot.title())
                            .text(chunk.text())
                            .score(score)
                            .build());
                }
            }
        }
        return results;
    }

    /**
     * A snapshot can be gone while its id stays in the per-user set (evicted key,
     * operator flush). Dropping the dangling member keeps the next recall short;
     * the note re-appears when its next index task publishes again.
     */
    private void prune(Long user, List<String> ids) {
        if (ids.isEmpty()) return;
        try {
            redis.opsForSet().remove(USERS + user, ids.toArray(String[]::new));
        } catch (Exception ex) {
            log.debug("Failed to prune stale vector ids for user {}", user, ex);
        }
    }
}
