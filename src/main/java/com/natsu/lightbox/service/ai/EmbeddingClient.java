package com.natsu.lightbox.service.ai;

import java.util.List;

/**
 * Client interface for generating vector embeddings from text.
 */
public interface EmbeddingClient {

    /**
     * Generate an embedding vector for a single text.
     *
     * @param text input text string
     * @return list of floating point numbers representing the embedding, or empty if disabled/unavailable
     */
    List<Float> embed(String text);

    /**
     * Generate embedding vectors for a batch of texts.
     *
     * @param texts list of input text strings
     * @return list of embedding vectors corresponding to each input text
     */
    List<List<Float>> embedBatch(List<String> texts);

    /**
     * Check if the embedding client is currently configured and capable of calling the remote model.
     */
    boolean isAvailable();

    /** Identifies the semantic space; never contains credentials. */
    default String indexSignature() {
        return getClass().getName();
    }
}
