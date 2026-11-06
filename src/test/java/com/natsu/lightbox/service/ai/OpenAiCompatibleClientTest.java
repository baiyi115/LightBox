package com.natsu.lightbox.service.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

class OpenAiCompatibleClientTest {

    private final AiProperties aiProperties = new AiProperties();
    private final OpenAiCompatibleClient client =
            new OpenAiCompatibleClient(mock(RestClient.class), aiProperties, new ObjectMapper());

    @Test
    void streamingCancellationShouldPropagateWithoutFallbackRequest() throws Exception {
        var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        var requests = new java.util.concurrent.atomic.AtomicInteger();
        server.createContext("/chat/completions", exchange -> {
            requests.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            byte[] body = ("data: {\"choices\":[{\"delta\":{\"content\":\"hello\"}}]}\n\n" + "data: [DONE]\n\n")
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            AiProperties properties = new AiProperties();
            properties.setEnabled(true);
            properties.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
            properties.setApiKey("test-key");
            properties.setModel("test-model");
            var streamingClient =
                    new OpenAiCompatibleClient(RestClient.builder().build(), properties, new ObjectMapper());
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> streamingClient.chatStream(
                            List.of(com.natsu.lightbox.service.agent.AgentMessage.user("test")), List.of(), chunk -> {
                                throw new java.util.concurrent.CancellationException("stopped");
                            }))
                    .isInstanceOf(java.util.concurrent.CancellationException.class);
            assertThat(requests.get()).isEqualTo(1);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void parseStringListShouldSupportJsonArray() {
        List<String> tags = client.parseStringList("[\"Java\", \"Spring Boot\", \"Java\"]", 5);

        assertThat(tags).containsExactly("Java", "Spring Boot");
    }

    @Test
    void parseStringListShouldFallbackToCommaSeparatedText() {
        List<String> tags = client.parseStringList("Java, Spring Boot\uFF0CRedis", 5);

        assertThat(tags).containsExactly("Java", "Spring Boot", "Redis");
    }
}
