package com.natsu.lightbox.controller;

import com.natsu.lightbox.common.ApiResponse;
import com.natsu.lightbox.common.PageResponse;
import com.natsu.lightbox.common.aop.OperationLog;
import com.natsu.lightbox.common.aop.RateLimit;
import com.natsu.lightbox.dto.CreateNoteRequest;
import com.natsu.lightbox.dto.NoteQueryRequest;
import com.natsu.lightbox.dto.UpdateNoteMetaRequest;
import com.natsu.lightbox.dto.UpdateNoteRequest;
import com.natsu.lightbox.service.NoteRevisionService;
import com.natsu.lightbox.service.NoteService;
import com.natsu.lightbox.service.async.AsyncTaskQueryService;
import com.natsu.lightbox.service.demo.DemoCapability;
import com.natsu.lightbox.service.demo.RequireDemoCapability;
import com.natsu.lightbox.vo.AsyncTaskResponse;
import com.natsu.lightbox.vo.NoteAiStatusResponse;
import com.natsu.lightbox.vo.NoteBacklinkResponse;
import com.natsu.lightbox.vo.NoteDetailResponse;
import com.natsu.lightbox.vo.NoteRevisionResponse;
import com.natsu.lightbox.vo.NoteSummaryResponse;
import com.natsu.lightbox.vo.NoteVersionResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.WebRequest;

@Validated
@Tag(name = "Note")
@RestController
@RequestMapping("/api/notes")
public class NoteController {

    private final com.natsu.lightbox.service.async.NoteAiCommandService aiCommands;
    private final NoteService noteService;
    private final NoteRevisionService noteRevisionService;
    private final AsyncTaskQueryService asyncTaskQueryService;

    public NoteController(
            NoteService noteService,
            NoteRevisionService noteRevisionService,
            AsyncTaskQueryService asyncTaskQueryService,
            com.natsu.lightbox.service.async.NoteAiCommandService aiCommands) {
        this.aiCommands = aiCommands;
        this.noteService = noteService;
        this.noteRevisionService = noteRevisionService;
        this.asyncTaskQueryService = asyncTaskQueryService;
    }

    @PostMapping
    @RequireDemoCapability(DemoCapability.NOTE_EDIT)
    @OperationLog(module = "NOTE", operationType = "CREATE", description = "Create note")
    public ApiResponse<Long> createNote(@Valid @RequestBody CreateNoteRequest request) {
        return ApiResponse.success(noteService.createNote(request));
    }

    @PutMapping("/{id}")
    @RequireDemoCapability(DemoCapability.NOTE_EDIT)
    public ApiResponse<NoteVersionResponse> updateNote(
            @PathVariable Long id, @Valid @RequestBody UpdateNoteRequest request) {
        return ApiResponse.success(noteService.updateNote(id, request));
    }

    @PostMapping("/{id}/move")
    @RequireDemoCapability(DemoCapability.NOTE_EDIT)
    public ApiResponse<Void> moveNote(
            @PathVariable Long id, @RequestBody com.natsu.lightbox.dto.MoveNoteRequest request) {
        noteService.moveNote(id, request);
        return ApiResponse.success();
    }

    @DeleteMapping("/{id}")
    @RequireDemoCapability(DemoCapability.NOTE_DELETE)
    @OperationLog(module = "NOTE", operationType = "DELETE", description = "Delete note")
    public ApiResponse<Void> deleteNote(@PathVariable Long id) {
        noteService.deleteNote(id);
        return ApiResponse.success();
    }

    @PostMapping("/{id}/restore")
    @RequireDemoCapability(DemoCapability.NOTE_EDIT)
    @OperationLog(module = "NOTE", operationType = "RESTORE", description = "Restore note")
    public ApiResponse<Void> restoreNote(@PathVariable Long id) {
        noteService.restoreNote(id);
        return ApiResponse.success();
    }

    @DeleteMapping("/{id}/purge")
    @RequireDemoCapability(DemoCapability.NOTE_DELETE)
    @OperationLog(module = "NOTE", operationType = "PURGE", description = "Purge note")
    public ApiResponse<Void> purgeNote(@PathVariable Long id) {
        noteService.purgeNote(id);
        return ApiResponse.success();
    }

    @GetMapping("/{id}")
    public ApiResponse<NoteDetailResponse> getNoteDetail(@PathVariable Long id) {
        return ApiResponse.success(noteService.getNoteDetail(id));
    }

    @GetMapping("/{id}/tasks")
    public ApiResponse<List<AsyncTaskResponse>> getNoteTasks(@PathVariable Long id) {
        return ApiResponse.success(asyncTaskQueryService.listTasksByNoteId(id));
    }

    /**
     * One request for the inspector's AI block: the open page used to fetch the
     * full detail (body included) plus the task list on every autosave.
     */
    @GetMapping("/{id}/ai-status")
    public ApiResponse<NoteAiStatusResponse> getNoteAiStatus(@PathVariable Long id) {
        NoteDetailResponse note = noteService.getFreshNoteDetail(id);
        return ApiResponse.success(NoteAiStatusResponse.builder()
                .summary(note.getSummary())
                .summaryStale(note.getSummaryStale())
                .summaryGeneratedAt(note.getSummaryGeneratedAt())
                .tasks(asyncTaskQueryService.listTasksByNoteId(id))
                .build());
    }

    @PostMapping("/{id}/tasks/{taskId}/retry")
    @RequireDemoCapability(DemoCapability.NOTE_EDIT)
    @RateLimit(permits = 5, windowSeconds = 60, key = "task-retry")
    public ApiResponse<Void> retryTask(@PathVariable Long id, @PathVariable Long taskId) {
        aiCommands.retry(id, taskId);
        return ApiResponse.success();
    }

    @PostMapping("/{id}/ai/regenerate")
    @RequireDemoCapability(DemoCapability.NOTE_EDIT)
    @RateLimit(permits = 3, windowSeconds = 60, key = "ai-regenerate")
    public ApiResponse<Void> regenerateAi(@PathVariable Long id) {
        aiCommands.regenerate(id);
        return ApiResponse.success();
    }

    @GetMapping
    public ApiResponse<PageResponse<NoteSummaryResponse>> listNotes(@Valid NoteQueryRequest request) {
        return ApiResponse.success(noteService.listNotes(request));
    }

    @GetMapping("/trash")
    public ApiResponse<PageResponse<NoteSummaryResponse>> listTrash(@Valid NoteQueryRequest request) {
        return ApiResponse.success(noteService.listTrash(request));
    }

    @GetMapping("/tree")
    public void getNoteTree(WebRequest webRequest, HttpServletResponse response) throws IOException {
        // The tree is one row per note (2000+ in large workspaces), so repeat
        // loads revalidate against a version ETag instead of moving it again.
        // The tag list rides along in the same body under the same stamp.
        String version = noteService.treeVersion();
        if (version != null) {
            // Weak, because the ETag identifies the tree itself: the body is
            // additionally gzip-encoded in transit (Tomcat refuses to compress a
            // response carrying a strong ETag, and the edge would rewrite it).
            String etag = "W/\"" + version + "\"";
            response.setHeader(HttpHeaders.ETAG, etag);
            response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-cache");
            if (webRequest.checkNotModified(etag)) {
                return;
            }
        }
        // Written by hand rather than returned, because the cached value is the
        // finished body: returning an object here would make Spring re-serialize
        // 2000 nodes on every request that the cache had already serialized.
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(noteService.getNoteTreeJson());
    }

    @GetMapping("/{id}/backlinks")
    public ApiResponse<List<NoteBacklinkResponse>> listBacklinks(@PathVariable Long id) {
        return ApiResponse.success(noteService.listBacklinks(id));
    }

    /** Downloads one page as Markdown; used by the inspector's export action. */
    @GetMapping("/{id}/export")
    public ResponseEntity<byte[]> exportNote(@PathVariable Long id) {
        NoteService.NoteExport export = noteService.exportMarkdown(id);
        return ResponseEntity.ok()
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename(export.fileName(), StandardCharsets.UTF_8)
                                .build()
                                .toString())
                .contentType(new MediaType("text", "markdown", StandardCharsets.UTF_8))
                .body(export.content().getBytes(StandardCharsets.UTF_8));
    }

    @GetMapping("/{id}/histories")
    public ApiResponse<PageResponse<NoteRevisionResponse>> listNoteHistories(
            @PathVariable Long id,
            @RequestParam(defaultValue = "1") @Min(value = 1, message = "Page number must be greater than 0")
                    long pageNum,
            @RequestParam(defaultValue = "10")
                    @Min(value = 1, message = "Page size must be greater than 0")
                    @Max(value = 100, message = "Page size must not exceed 100")
                    long pageSize) {
        return ApiResponse.success(noteRevisionService.listRevisions(id, pageNum, pageSize));
    }

    @GetMapping("/{id}/histories/{historyId}")
    public ApiResponse<NoteRevisionResponse> getNoteHistory(@PathVariable Long id, @PathVariable Long historyId) {
        return ApiResponse.success(noteRevisionService.getRevisionDetail(id, historyId));
    }

    @PostMapping("/{id}/histories/{historyId}/restore")
    @RequireDemoCapability(DemoCapability.NOTE_EDIT)
    @OperationLog(module = "NOTE", operationType = "RESTORE", description = "Restore note revision")
    public ApiResponse<Void> restoreNoteHistory(@PathVariable Long id, @PathVariable Long historyId) {
        noteRevisionService.restoreRevision(id, historyId);
        return ApiResponse.success();
    }

    @PatchMapping("/{id}")
    @RequireDemoCapability(DemoCapability.NOTE_EDIT)
    public ApiResponse<Void> updateNoteMeta(@PathVariable Long id, @RequestBody UpdateNoteMetaRequest request) {
        noteService.updateMeta(id, request);
        return ApiResponse.success();
    }
}
