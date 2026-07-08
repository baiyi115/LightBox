package com.natsu.lightbox.service.ai;

import java.util.List;

public interface AiClient {

    List<String> recommendTags(String title, String contentPlain);

    List<String> expandSearchKeywords(String question);

    List<String> extractSearchTopics(String question);

    String answerQuestion(String question, List<AiSearchReference> references);
}

