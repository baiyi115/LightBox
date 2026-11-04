package com.natsu.lightbox.service.ai;

import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.service.TagService;
import com.natsu.lightbox.service.async.TaskSkippedException;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class AiTagService {

    private final AiClient aiClient;
    private final AiRateLimiter aiRateLimiter;
    private final TagService tagService;

    /**
     * One model call; the tags are applied only if the note version is still
     * the one the recommendation was made for.
     */
    public void applyRecommendedTags(NoteEntity note) {
        aiRateLimiter.acquireForTask();
        List<String> tags;
        try {
            tags = aiClient.recommendTags(note.getTitle(), note.getContentPlain());
        } catch (Exception ex) {
            throw new IllegalStateException("AI tag generation failed", ex);
        }
        if (tags.isEmpty()) {
            throw new TaskSkippedException("AI recommended no tags");
        }
        tagService.applyRecommendedTagsForVersion(note, tags);
        log.info("Applied {} recommended tags to noteId={}", tags.size(), note.getId());
    }
}
