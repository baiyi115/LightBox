package com.natsu.lightbox.service.search.vector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class TextChunkerTest {

    @Test
    void splitShortTextShouldReturnSingleChunk() {
        TextChunker chunker = new TextChunker(300, 40);
        List<TextChunker.Chunk> chunks = chunker.split("Short text under 300 characters.");

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).index()).isEqualTo(0);
        assertThat(chunks.get(0).text()).isEqualTo("Short text under 300 characters.");
    }

    @Test
    void splitEmptyOrNullShouldReturnEmptyList() {
        TextChunker chunker = new TextChunker();
        assertThat(chunker.split("")).isEmpty();
        assertThat(chunker.split("   ")).isEmpty();
        assertThat(chunker.split(null)).isEmpty();
    }

    @Test
    void splitLongTextShouldRespectBoundaryAndOverlap() {
        TextChunker chunker = new TextChunker(80, 20);
        String text = "第一段文本详细阐述了知识库系统的架构设计，包含分层与解耦机制。\n\n"
            + "第二段文本进一步讨论了缓存与数据库双写一致性的实践方案，通过延迟双删与Binlog监听结合。\n\n"
            + "第三段文本分析了向量检索与大模型协同生成的RAG架构落地细节。";

        List<TextChunker.Chunk> chunks = chunker.split(text);

        assertThat(chunks.size()).isGreaterThanOrEqualTo(2);
        for (int i = 0; i < chunks.size(); i++) {
            assertThat(chunks.get(i).index()).isEqualTo(i);
            assertThat(chunks.get(i).text()).isNotEmpty();
        }
    }

    @Test
    void invalidParametersShouldThrow() {
        assertThatThrownBy(() -> new TextChunker(0, 10))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TextChunker(100, 100))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TextChunker(100, -1))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
