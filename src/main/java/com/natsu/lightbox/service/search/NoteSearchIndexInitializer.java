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
        try {
            IndexOperations indexOperations = elasticsearchOperations.indexOps(NoteDocument.class);
            if (!indexOperations.exists()) {
                indexOperations.createWithMapping();
            }
        } catch (Exception ex) {
            log.warn("Skip Elasticsearch index initialization because Elasticsearch is unavailable", ex);
        }
    }
}

