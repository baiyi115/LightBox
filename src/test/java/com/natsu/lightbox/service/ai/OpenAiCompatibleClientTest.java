package com.natsu.lightbox.service.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

class OpenAiCompatibleClientTest {

    private final AiProperties aiProperties = new AiProperties();
    private final OpenAiCompatibleClient client = new OpenAiCompatibleClient(
        mock(RestClient.class), aiProperties, new ObjectMapper());

    @Test
    void parseStringListShouldSupportJsonArray() {
        List<String> tags = client.parseStringList("[\"Java\", \"Spring Boot\", \"Java\"]", 5);

        assertThat(tags).containsExactly("Java", "Spring Boot");
    }

    @Test
    void parseStringListShouldFallbackToCommaSeparatedText() {
        List<String> tags = client.parseStringList("Java, Spring Boot\uFF0CElasticsearch", 5);

        assertThat(tags).containsExactly("Java", "Spring Boot", "Elasticsearch");
    }
}

