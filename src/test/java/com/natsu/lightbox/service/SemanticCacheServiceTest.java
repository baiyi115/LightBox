package com.natsu.lightbox.service;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SemanticCacheServiceTest {

    @Test
    @DisplayName("cosine similarity of identical vectors returns 1.0")
    void cosineSimilarityIdenticalVectors() {
        float[] a = {1.0f, 2.0f, 3.0f};
        float[] b = {1.0f, 2.0f, 3.0f};
        double result = SemanticCacheService.cosineSimilarity(a, b);
        assertThat(result).isCloseTo(1.0, org.assertj.core.data.Offset.offset(0.0001));
    }

    @Test
    @DisplayName("cosine similarity of orthogonal vectors returns 0.0")
    void cosineSimilarityOrthogonalVectors() {
        float[] a = {1.0f, 0.0f};
        float[] b = {0.0f, 1.0f};
        double result = SemanticCacheService.cosineSimilarity(a, b);
        assertThat(result).isCloseTo(0.0, org.assertj.core.data.Offset.offset(0.0001));
    }

    @Test
    @DisplayName("cosine similarity with zero vector returns 0.0")
    void cosineSimilarityZeroVector() {
        float[] a = {0.0f, 0.0f};
        float[] b = {1.0f, 2.0f};
        double result = SemanticCacheService.cosineSimilarity(a, b);
        assertThat(result).isEqualTo(0.0);
    }

    @Test
    @DisplayName("cosine similarity with different length vectors returns 0.0")
    void cosineSimilarityDifferentLengths() {
        float[] a = {1.0f, 2.0f};
        float[] b = {1.0f};
        double result = SemanticCacheService.cosineSimilarity(a, b);
        assertThat(result).isEqualTo(0.0);
    }

    @Test
    @DisplayName("cosine similarity of empty vectors returns 0.0")
    void cosineSimilarityEmptyVectors() {
        float[] a = {};
        float[] b = {};
        double result = SemanticCacheService.cosineSimilarity(a, b);
        assertThat(result).isEqualTo(0.0);
    }

    @Test
    @DisplayName("cosine similarity above threshold for semantically similar vectors")
    void cosineSimilarityAboveThreshold() {
        // Two vectors pointing in roughly the same direction
        float[] a = {0.8f, 0.6f, 0.0f};
        float[] b = {0.81f, 0.59f, 0.0f};
        double result = SemanticCacheService.cosineSimilarity(a, b);
        assertThat(result).isGreaterThan(0.99);
    }

    @Test
    @DisplayName("cosine similarity below threshold for dissimilar vectors")
    void cosineSimilarityBelowThreshold() {
        float[] a = {1.0f, 0.0f, 0.0f};
        float[] b = {-0.5f, 0.8f, 0.3f};
        double result = SemanticCacheService.cosineSimilarity(a, b);
        assertThat(result).isLessThan(0.1);
    }
}
