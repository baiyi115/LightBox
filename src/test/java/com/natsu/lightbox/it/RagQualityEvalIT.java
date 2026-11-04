package com.natsu.lightbox.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.common.MarkdownUtils;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.service.ai.EmbeddingClient;
import com.natsu.lightbox.service.search.vector.VectorSearchResult;
import com.natsu.lightbox.service.search.vector.VectorSearchService;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/**
 * Retrieval-quality harness for the T5 RAG chain: it indexes a small labelled
 * corpus through the production path (TextChunker → EmbeddingClient → Redis
 * vectors, plus the MySQL FULLTEXT path) and reports hit@1 / hit@5 / MRR and
 * latency for both, so the vector path can be compared against the keyword
 * baseline it is supposed to complement.
 *
 * <p>It is opt-in and needs a real embeddings endpoint, because the whole point
 * is to measure real semantic recall — a stubbed embedding client would produce
 * numbers that say nothing about retrieval quality. Enable with
 * {@code RAG_EVAL=1} and provider settings, e.g.</p>
 *
 * <pre>
 * RAG_EVAL=1 \
 * LIGHTBOX_AI_EMBEDDING_BASE_URL=https://api.siliconflow.cn/v1 \
 * LIGHTBOX_AI_EMBEDDING_API_KEY=sk-... \
 * LIGHTBOX_AI_EMBEDDING_MODEL=BAAI/bge-m3 \
 * ./mvnw -B verify -Dit.test=RagQualityEvalIT -Dfailsafe.failIfNoSpecifiedTests=false
 * </pre>
 *
 * <p>The report is printed as markdown and also written to
 * {@code target/rag-eval-report.md}. The only assertions are plumbing ones
 * (the corpus is indexed, the embedding endpoint returns vectors): a missing
 * or broken endpoint must fail loudly rather than quietly emit "0% recall".</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@EnabledIfEnvironmentVariable(named = "RAG_EVAL", matches = "1")
class RagQualityEvalIT {

    private static final int TOP_K = 5;
    private static final double MIN_SCORE = 0.35;

    @Container
    @ServiceConnection
    static final MySQLContainer<?> MYSQL =
            new MySQLContainer<>(DockerImageName.parse("mysql:8.0.39")).withDatabaseName("lightbox");

    @Container
    @ServiceConnection
    static final GenericContainer<?> REDIS =
            new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private NoteMapper noteMapper;

    @Autowired
    private VectorSearchService vectorSearchService;

    @Autowired
    private EmbeddingClient embeddingClient;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private Long userId;
    private final Map<String, Long> noteIdByKey = new LinkedHashMap<>();

    @BeforeEach
    void setUp() throws Exception {
        assumeTrue(
                embeddingClient.isAvailable(),
                "No embeddings endpoint configured (LIGHTBOX_AI_EMBEDDING_BASE_URL / _API_KEY).");
        assumeTrue(
                embeddingClient.isAvailable(),
                "No embeddings endpoint configured (LIGHTBOX_AI_EMBEDDING_BASE_URL / _API_KEY).");

        jdbcTemplate.execute("DELETE FROM note");
        jdbcTemplate.execute("DELETE FROM `user`");
        jdbcTemplate.update(
                "INSERT INTO `user` (username, password, email) VALUES ('rag-eval', 'x', 'rag-eval@example.com')");
        userId = jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);

        List<JsonNode> corpus = readJsonl("rag-eval/corpus.jsonl");
        for (JsonNode note : corpus) {
            String key = note.get("key").asText();
            String title = note.get("title").asText();
            String contentMd = note.get("contentMd").asText();
            String contentPlain = MarkdownUtils.toPlainText(contentMd);

            NoteEntity entity = new NoteEntity();
            entity.setUserId(userId);
            entity.setTitle(title);
            entity.setContentMd(contentMd);
            entity.setContentPlain(contentPlain);
            entity.setSortOrder(0);
            entity.setPinned(false);
            noteMapper.insert(entity);
            noteIdByKey.put(key, entity.getId());
            vectorSearchService.indexNote(userId, entity.getId(), title, contentPlain);
        }
    }

    @Test
    void vectorRecallShouldBeMeasuredAgainstTheFulltextBaseline() throws Exception {
        List<JsonNode> queries = readJsonl("rag-eval/queries.jsonl");
        assertThat(queries).isNotEmpty();

        // Guard: an endpoint that answers but returns nothing usable would make
        // every vector metric look like a quality result of 0.
        assertThat(embeddingClient.embed("自检"))
                .as("embedding endpoint must return a vector")
                .isNotEmpty();

        List<QueryOutcome> outcomes = new ArrayList<>();
        for (JsonNode query : queries) {
            String text = query.get("query").asText();
            List<Long> expected = new ArrayList<>();
            for (JsonNode id : query.get("expected")) {
                expected.add(noteIdByKey.get(id.asText()));
            }
            outcomes.add(new QueryOutcome(
                    text,
                    query.get("type").asText(),
                    expected,
                    timed(() -> vectorTopK(text)),
                    timed(() -> fulltextTopK(text))));
        }

        String report = renderReport(outcomes);
        System.out.println(report);
        Files.writeString(Path.of("target", "rag-eval-report.md"), report, StandardCharsets.UTF_8);
    }

    private List<Long> vectorTopK(String query) {
        List<VectorSearchResult> hits = vectorSearchService.search(userId, query, TOP_K * 4, MIN_SCORE);
        List<Long> ordered = new ArrayList<>();
        for (VectorSearchResult hit : hits) {
            if (!ordered.contains(hit.getNoteId()) && ordered.size() < TOP_K) {
                ordered.add(hit.getNoteId());
            }
        }
        return ordered;
    }

    private List<Long> fulltextTopK(String query) {
        return noteMapper.searchByFulltext(userId, query, TOP_K, 0).stream()
                .map(NoteEntity::getId)
                .distinct()
                .limit(TOP_K)
                .toList();
    }

    private TimedResult timed(java.util.function.Supplier<List<Long>> call) {
        long start = System.nanoTime();
        List<Long> ids = call.get();
        return new TimedResult(ids, (System.nanoTime() - start) / 1_000_000.0);
    }

    private String renderReport(List<QueryOutcome> outcomes) {
        StringBuilder sb = new StringBuilder();
        sb.append("### RAG 检索质量实测（").append(java.time.LocalDate.now()).append("）\n\n");
        sb.append("语料 ")
                .append(noteIdByKey.size())
                .append(" 篇笔记，标注查询 ")
                .append(outcomes.size())
                .append(" 条，top-k=")
                .append(TOP_K)
                .append("，向量相似度阈值 ")
                .append(MIN_SCORE)
                .append("，embedding 模型 ")
                .append(System.getenv().getOrDefault("LIGHTBOX_AI_EMBEDDING_MODEL", "(default)"))
                .append("\n\n");
        sb.append("| 查询 | 类型 | 期望笔记 | 向量 top-1 | 向量命中@5 | 向量耗时(ms) | 全文命中@5 | 全文耗时(ms) |\n");
        sb.append("|---|---|---|---|---|---|---|---|\n");
        for (QueryOutcome o : outcomes) {
            sb.append("| ")
                    .append(o.query())
                    .append(" | ")
                    .append(o.type())
                    .append(" | ")
                    .append(o.expected())
                    .append(" | ")
                    .append(o.vector().ids().isEmpty() ? "-" : o.vector().ids().get(0))
                    .append(" | ")
                    .append(hit(o) ? "✓" : "✗")
                    .append(" | ")
                    .append(String.format("%.1f", o.vector().millis()))
                    .append(" | ")
                    .append(hitFulltext(o) ? "✓" : "✗")
                    .append(" | ")
                    .append(String.format("%.1f", o.fulltext().millis()))
                    .append(" |\n");
        }
        long vectorHits = outcomes.stream().filter(this::hit).count();
        long fulltextHits = outcomes.stream().filter(this::hitFulltext).count();
        double vectorTop1 = outcomes.stream()
                .filter(o -> !o.vector().ids().isEmpty()
                        && o.expected().contains(o.vector().ids().get(0)))
                .count();
        double fulltextTop1 = outcomes.stream()
                .filter(o -> !o.fulltext().ids().isEmpty()
                        && o.expected().contains(o.fulltext().ids().get(0)))
                .count();
        double vectorMrr = outcomes.stream()
                .mapToDouble(o -> reciprocalRank(o.vector().ids(), o.expected()))
                .average()
                .orElse(0);
        double fulltextMrr = outcomes.stream()
                .mapToDouble(o -> reciprocalRank(o.fulltext().ids(), o.expected()))
                .average()
                .orElse(0);

        sb.append("\n**汇总**（n=").append(outcomes.size()).append("）\n\n");
        sb.append("| 路径 | hit@1 | hit@5 | MRR | 平均耗时(ms) |\n|---|---|---|---|---|\n");
        sb.append("| 向量检索 | ")
                .append(pct(vectorTop1, outcomes.size()))
                .append(" | ")
                .append(pct(vectorHits, outcomes.size()))
                .append(" | ")
                .append(String.format("%.3f", vectorMrr))
                .append(" | ")
                .append(String.format(
                        "%.1f",
                        outcomes.stream()
                                .mapToDouble(o -> o.vector().millis())
                                .average()
                                .orElse(0)))
                .append(" |\n");
        sb.append("| 全文检索 (ngram FULLTEXT) | ")
                .append(pct(fulltextTop1, outcomes.size()))
                .append(" | ")
                .append(pct(fulltextHits, outcomes.size()))
                .append(" | ")
                .append(String.format("%.3f", fulltextMrr))
                .append(" | ")
                .append(String.format(
                        "%.1f",
                        outcomes.stream()
                                .mapToDouble(o -> o.fulltext().millis())
                                .average()
                                .orElse(0)))
                .append(" |\n");
        return sb.toString();
    }

    private boolean hit(QueryOutcome o) {
        return o.vector().ids().stream().anyMatch(o.expected()::contains);
    }

    private boolean hitFulltext(QueryOutcome o) {
        return o.fulltext().ids().stream().anyMatch(o.expected()::contains);
    }

    private static double reciprocalRank(List<Long> ranked, List<Long> expected) {
        for (int i = 0; i < ranked.size(); i++) {
            if (expected.contains(ranked.get(i))) {
                return 1.0 / (i + 1);
            }
        }
        return 0.0;
    }

    private static String pct(double hits, int total) {
        return String.format("%.1f%% (%d/%d)", 100.0 * hits / total, (long) hits, total);
    }

    private List<JsonNode> readJsonl(String resource) throws Exception {
        List<JsonNode> rows = new ArrayList<>();
        try (InputStream in = getClass().getClassLoader().getResourceAsStream(resource)) {
            assertThat(in).as("missing test resource %s", resource).isNotNull();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (!line.isBlank()) {
                        rows.add(objectMapper.readTree(line));
                    }
                }
            }
        }
        return rows;
    }

    private record TimedResult(List<Long> ids, double millis) {}

    private record QueryOutcome(
            String query, String type, List<Long> expected, TimedResult vector, TimedResult fulltext) {}
}
