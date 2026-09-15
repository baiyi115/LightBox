package com.natsu.lightbox.service.search.vector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.data.Offset.offset;

import java.util.List;
import org.junit.jupiter.api.Test;

class VectorMathTest {

    @Test
    void cosineSimilarityIdenticalVectorsShouldBeOne() {
        List<Float> v1 = List.of(1.0f, 2.0f, 3.0f);
        List<Float> v2 = List.of(1.0f, 2.0f, 3.0f);

        double similarity = VectorMath.cosineSimilarity(v1, v2);
        assertThat(similarity).isCloseTo(1.0, offset(0.0001));
    }

    @Test
    void cosineSimilarityOrthogonalVectorsShouldBeZero() {
        List<Float> v1 = List.of(1.0f, 0.0f);
        List<Float> v2 = List.of(0.0f, 1.0f);

        double similarity = VectorMath.cosineSimilarity(v1, v2);
        assertThat(similarity).isCloseTo(0.0, offset(0.0001));
    }

    @Test
    void cosineSimilarityOppositeVectorsShouldBeMinusOne() {
        List<Float> v1 = List.of(1.0f, 0.0f);
        List<Float> v2 = List.of(-1.0f, 0.0f);

        double similarity = VectorMath.cosineSimilarity(v1, v2);
        assertThat(similarity).isCloseTo(-1.0, offset(0.0001));
    }

    @Test
    void byteArraySerializationRoundTrip() {
        List<Float> original = List.of(0.123f, -0.456f, 7.89f);
        byte[] bytes = VectorMath.toByteArray(original);
        assertThat(bytes).hasSize(original.size() * 4);

        List<Float> recovered = VectorMath.fromByteArray(bytes);
        assertThat(recovered).hasSize(original.size());
        for (int i = 0; i < original.size(); i++) {
            assertThat(recovered.get(i)).isCloseTo(original.get(i), offset(0.00001f));
        }
    }
}
