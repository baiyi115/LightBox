package com.natsu.lightbox.service.search;

import com.natsu.lightbox.common.PageResponse;
import com.natsu.lightbox.dto.AiSearchRequest;
import com.natsu.lightbox.dto.NoteSearchRequest;
import com.natsu.lightbox.service.ai.AiSearchReference;
import com.natsu.lightbox.vo.AiSearchAnswerResponse;
import com.natsu.lightbox.vo.NoteSearchResponse;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;

@Service
public class NoteSearchService {

    private final NoteSearchIndexOperations indexOperations;
    private final NoteKeywordSearcher keywordSearcher;
    private final NoteAiAnswerService aiAnswerService;

    public NoteSearchService(NoteSearchIndexOperations indexOperations,
                             NoteKeywordSearcher keywordSearcher,
                             NoteAiAnswerService aiAnswerService) {
        this.indexOperations = indexOperations;
        this.keywordSearcher = keywordSearcher;
        this.aiAnswerService = aiAnswerService;
    }

    public void sync(NoteDocument document) {
        indexOperations.sync(document);
    }

    public void syncBatch(List<NoteDocument> documents) {
        indexOperations.syncBatch(documents);
    }

    public void delete(Long noteId, Long userId) {
        indexOperations.delete(noteId, userId);
    }

    public PageResponse<NoteSearchResponse> search(NoteSearchRequest request) {
        return keywordSearcher.search(request);
    }

    public AiSearchAnswerResponse ask(AiSearchRequest request) {
        return aiAnswerService.ask(request);
    }

    public List<AiSearchReference> searchNotes(String query, Long userId) {
        return aiAnswerService.searchNotes(query, userId);
    }

    public Optional<String> getNoteContentById(Long noteId, Long userId) {
        return indexOperations.getNoteContentById(noteId, userId);
    }
}
