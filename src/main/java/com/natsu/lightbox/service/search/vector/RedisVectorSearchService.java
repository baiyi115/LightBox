package com.natsu.lightbox.service.search.vector;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.common.ContentFingerprint;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.service.ai.EmbeddingClient;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.PriorityQueue;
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
    private static final String QUERY_VECTORS = "lightbox:vec:query:";
    /** Embeddings are deterministic per model, so the TTL only bounds memory. */
    private static final Duration QUERY_VECTOR_TTL = Duration.ofHours(1);

    private static final int RECALL_BATCH_SIZE = 128;
    private static final Comparator<RankedResult> WORST_FIRST = Comparator.comparingDouble(
                    (RankedResult ranked) -> ranked.result().getScore())
            .thenComparing(Comparator.comparingLong(RankedResult::order).reversed());

    private record RankedResult(VectorSearchResult result, long order) {}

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

    /**
     * Query embeddings are an outbound call on a hot path, and agents re-search
     * with near-identical wording. The cache is keyed by model and a digest of the
     * query, so no note or query text is stored in a key name.
     */
    private List<Float> queryVector(String model, String query) {
        String text = query.trim();
        String cacheKey = QUERY_VECTORS + model + ":" + digest(text);
        try {
            String cached = redis.opsForValue().get(cacheKey);
            if (cached != null) {
                List<Float> vector = json.readValue(cached, new TypeReference<List<Float>>() {});
                if (vector != null && !vector.isEmpty()) return vector;
            }
        } catch (Exception ex) {
            log.warn("Query embedding cache read failed", ex);
        }
        List<Float> vector = embeddings.embed(text);
        if (vector != null && !vector.isEmpty()) {
            try {
                redis.opsForValue().set(cacheKey, json.writeValueAsString(vector), QUERY_VECTOR_TTL);
            } catch (Exception ex) {
                log.warn("Query embedding cache write failed", ex);
            }
        }
        return vector;
    }

    private static String digest(String value) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                hex.append(Character.forDigit((b >> 4) & 0xf, 16)).append(Character.forDigit(b & 0xf, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException ex) {
            // SHA-256 is mandatory in every JRE; the hash is only a cache key.
            throw new IllegalStateException(ex);
        }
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
        if (user == null || !StringUtils.hasText(query) || limit <= 0 || !isAvailable()) return List.of();
        try {
            String model = embeddings.indexSignature();
            List<Float> vector = queryVector(model, query);
            if (vector == null || vector.isEmpty()) return List.of();
            Set<String> ids = redis.opsForSet().members(USERS + user);
            if (ids == null || ids.isEmpty()) return List.of();

            List<Long> noteIds = new ArrayList<>(RECALL_BATCH_SIZE);
            List<String> stale = new ArrayList<>();
            PriorityQueue<RankedResult> best = new PriorityQueue<>(WORST_FIRST);
            long order = 0;
            for (String id : ids) {
                try {
                    noteIds.add(Long.valueOf(id));
                } catch (NumberFormatException ex) {
                    stale.add(id);
                }
                if (noteIds.size() == RECALL_BATCH_SIZE) {
                    order = score(
                            loadSnapshots(user, model, noteIds, stale), user, vector, minScore, best, limit, order);
                    noteIds.clear();
                    prune(user, stale);
                    stale.clear();
                }
                if (stale.size() >= RECALL_BATCH_SIZE) {
                    prune(user, stale);
                    stale.clear();
                }
            }
            if (!noteIds.isEmpty()) {
                score(loadSnapshots(user, model, noteIds, stale), user, vector, minScore, best, limit, order);
            }
            prune(user, stale);
            return best.stream()
                    .sorted(WORST_FIRST.reversed())
                    .map(RankedResult::result)
                    .toList();
        } catch (Exception ex) {
            log.warn("Vector recall unavailable", ex);
            return List.of();
        }
    }

    /** Read one bounded snapshot batch, then re-check its source rows before scoring. */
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

    private long score(
            Map<Long, Snapshot> snapshots,
            Long user,
            List<Float> vector,
            double minScore,
            PriorityQueue<RankedResult> best,
            int limit,
            long order) {
        if (snapshots.isEmpty()) return order;
        Map<Long, NoteEntity> current = notes
                .selectList(new LambdaQueryWrapper<NoteEntity>()
                        .select(
                                NoteEntity::getId,
                                NoteEntity::getUserId,
                                NoteEntity::getTitle,
                                NoteEntity::getContentPlain,
                                NoteEntity::getDeletedAt)
                        .eq(NoteEntity::getUserId, user)
                        .isNull(NoteEntity::getDeletedAt)
                        .in(NoteEntity::getId, snapshots.keySet()))
                .stream()
                .collect(Collectors.toMap(NoteEntity::getId, Function.identity()));
        for (Map.Entry<Long, Snapshot> entry : snapshots.entrySet()) {
            Snapshot snapshot = entry.getValue();
            if (!matches(current.get(entry.getKey()), user, snapshot.fingerprint())) continue;
            for (Chunk chunk : snapshot.chunks()) {
                double score = VectorMath.cosineSimilarity(vector, chunk.vector());
                if (!(score >= minScore)) continue;
                RankedResult candidate = new RankedResult(
                        VectorSearchResult.builder()
                                .noteId(entry.getKey())
                                .chunkIndex(chunk.index())
                                .title(snapshot.title())
                                .text(chunk.text())
                                .score(score)
                                .build(),
                        order++);
                if (best.size() < limit) {
                    best.add(candidate);
                } else if (WORST_FIRST.compare(candidate, best.peek()) > 0) {
                    best.poll();
                    best.add(candidate);
                }
            }
        }
        return order;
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
