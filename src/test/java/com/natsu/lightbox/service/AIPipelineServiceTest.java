package com.natsu.lightbox.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.service.ai.AIPipelineService;
import com.natsu.lightbox.service.ai.AiKeywordService;
import com.natsu.lightbox.service.ai.AiPipelineTaskRunner;
import com.natsu.lightbox.service.ai.AiSummaryService;
import com.natsu.lightbox.service.ai.AiTagService;
import java.util.concurrent.Executor;
import org.junit.jupiter.api.Test;

class AIPipelineServiceTest {

    @Test
    void afterNoteSavedShouldDispatchEachTaskOnceWithUserScope() {
        AiTagService aiTagService = mock(AiTagService.class);
        AiSummaryService aiSummaryService = mock(AiSummaryService.class);
        AiKeywordService aiKeywordService = mock(AiKeywordService.class);
        AiPipelineTaskRunner taskRunner = mock(AiPipelineTaskRunner.class);
        Executor directExecutor = Runnable::run;
        AIPipelineService service = new AIPipelineService(
            aiTagService, aiSummaryService, aiKeywordService, taskRunner, directExecutor);
        NoteEntity note = new NoteEntity();
        note.setId(100L);
        note.setUserId(7L);
        note.setTitle("Roadmap");
        note.setContentPlain("Deployment plan");

        service.afterNoteSaved(note);

        verify(taskRunner).run(eq("tag"), eq(100L), eq(7L), anyString(), any(Runnable.class));
        verify(taskRunner).run(eq("summary"), eq(100L), eq(7L), anyString(), any(Runnable.class));
        verify(taskRunner).run(eq("keyword"), eq(100L), eq(7L), anyString(), any(Runnable.class));
    }
}
