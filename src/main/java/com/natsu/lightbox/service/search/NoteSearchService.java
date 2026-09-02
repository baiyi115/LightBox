package com.natsu.lightbox.service.search;

import com.natsu.lightbox.common.PageResponse;
import com.natsu.lightbox.dto.AiSearchRequest;
import com.natsu.lightbox.dto.NoteSearchRequest;
import com.natsu.lightbox.service.ai.AiSearchReference;
import com.natsu.lightbox.vo.AiSearchAnswerResponse;
import com.natsu.lightbox.vo.NoteSearchResponse;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
public class NoteSearchService {

    private final NoteKeywordSearcher keywordSearcher;
    private final NoteAiAnswerService aiAnswerService;

    public NoteSearchService(NoteKeywordSearcher keywordSearcher,
                             NoteAiAnswerService aiAnswerService) {
        this.keywordSearcher = keywordSearcher;
        this.aiAnswerService = aiAnswerService;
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

}
