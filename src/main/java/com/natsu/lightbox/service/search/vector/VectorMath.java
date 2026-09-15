package com.natsu.lightbox.service.search.vector;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

/**
 * Utility operations for float embeddings: cosine similarity and binary serialization
 * compatible with RediSearch VECTOR type (FLOAT32 little-endian).
 */
public final class VectorMath {

    private VectorMath() {
    }

    public static double cosineSimilarity(List<Float> v1, List<Float> v2) {
        if (v1 == null || v2 == null || v1.isEmpty() || v1.size() != v2.size()) {
            return 0.0;
        }

        double dotProduct = 0.0;
        double normA = 0.0;
        double normB = 0.0;

        for (int i = 0; i < v1.size(); i++) {
            float a = v1.get(i);
            float b = v2.get(i);
            dotProduct += a * b;
            normA += a * a;
            normB += b * b;
        }

        if (normA <= 0.0 || normB <= 0.0) {
            return 0.0;
        }
        return dotProduct / (Math.sqrt(normA) * Math.sqrt(normB));
    }

    public static byte[] toByteArray(List<Float> vector) {
        if (vector == null || vector.isEmpty()) {
            return new byte[0];
        }
        ByteBuffer buffer = ByteBuffer.allocate(vector.size() * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (Float f : vector) {
            buffer.putFloat(f != null ? f : 0.0f);
        }
        return buffer.array();
    }

    public static List<Float> fromByteArray(byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length % 4 != 0) {
            return List.of();
        }
        ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        int count = bytes.length / 4;
        List<Float> vector = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            vector.add(buffer.getFloat());
        }
        return vector;
    }
}
