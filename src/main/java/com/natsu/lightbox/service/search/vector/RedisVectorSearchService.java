package com.natsu.lightbox.service.search.vector;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.service.ai.AiProperties;
import com.natsu.lightbox.service.ai.EmbeddingClient;

import lombok.extern.slf4j.Slf4j;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.util.DigestUtils;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.util.*;

@Slf4j
@Service
public class RedisVectorSearchService implements VectorSearchService {
    private static final String USERS = "lightbox:vec:user_notes:";
    private static final DefaultRedisScript<Long> PUBLISH =
            new DefaultRedisScript<>(
                    """
local old = redis.call('GET', KEYS[1])
if old and tonumber(cjson.decode(old).version) > tonumber(ARGV[2]) then return 0 end
redis.call('SET', KEYS[1], ARGV[1], 'EX', 604800)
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

    public record Snapshot(
            long version, String fingerprint, String model, String title, List<Chunk> chunks) {}

    public RedisVectorSearchService(
            StringRedisTemplate redis,
            EmbeddingClient embeddings,
            AiProperties properties,
            ObjectMapper json) {
        this(redis, embeddings, properties, json, null);
    }

    @Autowired
    public RedisVectorSearchService(
            StringRedisTemplate redis,
            EmbeddingClient embeddings,
            AiProperties properties,
            ObjectMapper json,
            NoteMapper notes) {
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

    private static String fingerprint(String title, String content) {
        return DigestUtils.md5DigestAsHex(
                (Objects.toString(title, "") + "\0" + Objects.toString(content, ""))
                        .getBytes(StandardCharsets.UTF_8));
    }

    private boolean matches(NoteEntity note, Long user, String fingerprint) {
        return note != null
                && user.equals(note.getUserId())
                && note.getDeletedAt() == null
                && fingerprint.equals(fingerprint(note.getTitle(), note.getContentPlain()));
    }

    @Override
    public void indexNote(Long user, Long note, String title, String content) {
        if (user == null || note == null || !isAvailable()) return;
        String model = embeddings.indexSignature();
        String fingerprint = fingerprint(title, content);
        NoteEntity source = notes == null ? null : notes.selectById(note);
        if (notes != null && !matches(source, user, fingerprint)) return;
        long version = source == null || source.getVersion() == null ? 0 : source.getVersion();
        List<TextChunker.Chunk> parts =
                chunker.split(Objects.toString(title, "") + "\n\n" + Objects.toString(content, ""));
        List<List<Float>> vectors =
                parts.isEmpty()
                        ? List.of()
                        : embeddings.embedBatch(
                                parts.stream().map(TextChunker.Chunk::text).toList());
        if (vectors.size() != parts.size()
                || vectors.stream()
                        .anyMatch(
                                v ->
                                        v == null
                                                || v.isEmpty()
                                                || v.stream()
                                                        .anyMatch(
                                                                value ->
                                                                        value == null
                                                                                || !Float.isFinite(
                                                                                        value)))
                || (!vectors.isEmpty()
                        && vectors.stream().anyMatch(v -> v.size() != vectors.get(0).size())))
            throw new IllegalStateException("Embedding returned missing vectors");
        if (!Objects.equals(model, embeddings.indexSignature()))
            throw new IllegalStateException("Embedding configuration changed; retry required");
        if (notes != null && !matches(notes.selectById(note), user, fingerprint)) return;
        List<Chunk> chunks = new ArrayList<>();
        for (int i = 0; i < parts.size(); i++)
            chunks.add(new Chunk(parts.get(i).index(), parts.get(i).text(), vectors.get(i)));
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
            return model.equals(index.model())
                    && matches(note, note.getUserId(), index.fingerprint());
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
            List<String> orderedIds = new ArrayList<>(ids);
            List<String> payloads =
                    redis.opsForValue()
                            .multiGet(
                                    orderedIds.stream()
                                            .map(id -> key(user, Long.valueOf(id), model))
                                            .toList());
            if (payloads == null) return List.of();
            List<VectorSearchResult> results = new ArrayList<>();
            for (int i = 0; i < payloads.size(); i++) {
                if (payloads.get(i) == null) continue;
                Snapshot snapshot = json.readValue(payloads.get(i), Snapshot.class);
                Long noteId = Long.valueOf(orderedIds.get(i));
                if (!Objects.equals(model, snapshot.model())) continue;
                if (notes != null
                        && !matches(notes.selectById(noteId), user, snapshot.fingerprint()))
                    continue;
                for (Chunk chunk : snapshot.chunks()) {
                    double score = VectorMath.cosineSimilarity(vector, chunk.vector());
                    if (score >= minScore)
                        results.add(
                                VectorSearchResult.builder()
                                        .noteId(noteId)
                                        .chunkIndex(chunk.index())
                                        .title(snapshot.title())
                                        .text(chunk.text())
                                        .score(score)
                                        .build());
                }
            }
            results.sort(Comparator.comparingDouble(VectorSearchResult::getScore).reversed());
            return results.stream().limit(limit).toList();
        } catch (Exception ex) {
            log.warn("Vector recall unavailable", ex);
            return List.of();
        }
    }
}
