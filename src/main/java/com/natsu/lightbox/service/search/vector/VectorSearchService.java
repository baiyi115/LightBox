package com.natsu.lightbox.service.search.vector;

import java.util.List;

public interface VectorSearchService {

    /**
     * Splits note content into semantic chunks, generates embeddings, and saves them to vector index.
     */
    void indexNote(Long userId, Long noteId, String title, String contentPlain);

    /**
     * Removes all vector chunks associated with the note.
     */
    void deleteNote(Long userId, Long noteId);

    /**
     * Searches notes by semantic vector similarity.
     *
     * @param userId owner of the notes
     * @param query text query to embed and search
     * @param limit maximum number of top results
     * @param minScore minimum cosine similarity threshold (e.g. 0.4)
     * @return top matching chunks ranked by similarity score descending
     */
    List<VectorSearchResult> search(Long userId, String query, int limit, double minScore);

    /**
     * Checks whether vector search is enabled and operational.
     */
    boolean isAvailable();

    default boolean isIndexed(com.natsu.lightbox.entity.NoteEntity note) {
        return false;
    }
}
