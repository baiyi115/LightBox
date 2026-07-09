package com.natsu.lightbox.service.search;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationRunner;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.IndexOperations;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class NoteSearchIndexInitializer implements ApplicationRunner {

    private final ElasticsearchOperations elasticsearchOperations;

    public NoteSearchIndexInitializer(ElasticsearchOperations elasticsearchOperations) {
        this.elasticsearchOperations = elasticsearchOperations;
    }

    @Override
    public void run(org.springframework.boot.ApplicationArguments args) {
        createIndexIfAbsent(NoteDocument.class, "main note search index");
        createIndexIfAbsent(NoteChunkDocument.class, "note chunk (embedding) index");
    }

    private void createIndexIfAbsent(Class<?> documentClass, String description) {
        try {
            IndexOperations indexOps = elasticsearchOperations.indexOps(documentClass);
            if (!indexOps.exists()) {
                indexOps.createWithMapping();
                log.info("Created Elasticsearch {} with mapping", description);
            }
        } catch (Exception ex) {
            log.warn("Skip Elasticsearch {} initialization because ES is unavailable", description, ex);
        }
    }

    public void rebuildIndex() {
        try {
            IndexOperations indexOps = elasticsearchOperations.indexOps(NoteDocument.class);
            if (indexOps.exists()) {
                indexOps.delete();
                log.info("Deleted existing Elasticsearch note index for rebuild");
            }
            indexOps.createWithMapping();
            log.info("Recreated Elasticsearch note index with updated mapping");
        } catch (Exception ex) {
            log.error("Failed to rebuild Elasticsearch note index", ex);
            throw new RuntimeException("Note index rebuild failed", ex);
        }
    }

    public void rebuildChunkIndex() {
        try {
            IndexOperations indexOps = elasticsearchOperations.indexOps(NoteChunkDocument.class);
            if (indexOps.exists()) {
                indexOps.delete();
                log.info("Deleted existing Elasticsearch chunk index for rebuild");
            }
            indexOps.createWithMapping();
            log.info("Recreated Elasticsearch chunk index with updated mapping");
        } catch (Exception ex) {
            log.error("Failed to rebuild Elasticsearch chunk index", ex);
            throw new RuntimeException("Chunk index rebuild failed", ex);
        }
    }
}
