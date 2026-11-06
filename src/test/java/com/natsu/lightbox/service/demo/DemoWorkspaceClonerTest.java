package com.natsu.lightbox.service.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.entity.AgentConversationEntity;
import com.natsu.lightbox.entity.AgentMessageEntity;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.entity.NoteRevisionEntity;
import com.natsu.lightbox.entity.NoteShareEntity;
import com.natsu.lightbox.entity.TagEntity;
import com.natsu.lightbox.mapper.AgentConversationMapper;
import com.natsu.lightbox.mapper.AgentMessageMapper;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.mapper.NoteRevisionMapper;
import com.natsu.lightbox.mapper.NoteShareMapper;
import com.natsu.lightbox.mapper.NoteTagMapper;
import com.natsu.lightbox.mapper.TagMapper;
import com.natsu.lightbox.service.NoteLinkService;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class DemoWorkspaceClonerTest {

    @Mock
    private NoteMapper noteMapper;

    @Mock
    private TagMapper tagMapper;

    @Mock
    private NoteTagMapper noteTagMapper;

    @Mock
    private NoteRevisionMapper noteRevisionMapper;

    @Mock
    private NoteShareMapper noteShareMapper;

    @Mock
    private AgentConversationMapper conversationMapper;

    @Mock
    private AgentMessageMapper messageMapper;

    @Mock
    private DemoResources resources;

    @Mock
    private NoteLinkService noteLinkService;

    private DemoWorkspaceCloner cloner;
    private final List<NoteEntity> notes = new ArrayList<>();
    private final List<NoteEntity> noteUpdates = new ArrayList<>();
    private final List<TagEntity> tags = new ArrayList<>();
    private final List<NoteShareEntity> shares = new ArrayList<>();
    private final List<AgentConversationEntity> conversations = new ArrayList<>();
    private final List<AgentMessageEntity> messages = new ArrayList<>();

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = new ObjectMapper();
        cloner = new DemoWorkspaceCloner(
                noteMapper,
                tagMapper,
                noteTagMapper,
                noteRevisionMapper,
                noteShareMapper,
                conversationMapper,
                messageMapper,
                new DemoReferenceRewriter(objectMapper),
                resources,
                noteLinkService);
        when(resources.prepare(any(), any(), org.mockito.ArgumentMatchers.eq(false)))
                .thenAnswer(call -> call.getArgument(0));
        assignNoteIds(noteMapper, notes, new AtomicLong(200));
        assignTagIds(tagMapper, tags, new AtomicLong(300));
        assignConversationIds(conversationMapper, conversations, new AtomicLong(400));
        when(noteMapper.updateById(any(NoteEntity.class))).thenAnswer(invocation -> {
            noteUpdates.add(invocation.getArgument(0));
            return 1;
        });
        when(noteShareMapper.insert(any(NoteShareEntity.class))).thenAnswer(invocation -> {
            shares.add(invocation.getArgument(0));
            return 1;
        });
        when(messageMapper.insert(any(AgentMessageEntity.class))).thenAnswer(invocation -> {
            messages.add(invocation.getArgument(0));
            return 1;
        });
    }

    @Test
    void cloneShouldReplayFoldersAsPagesAndRewriteRuntimeReferences() throws Exception {
        DemoWorkspaceSnapshot snapshot = snapshot();

        DemoCloneResult result = cloner.clone(snapshot, 99L);

        // Two empty pages are created first, then the two real notes.
        assertThat(result.folderIds()).containsEntry("folder-1", 200L).containsEntry("folder-2", 201L);
        assertThat(result.noteIds()).containsEntry("note-10", 202L).containsEntry("note-11", 203L);
        assertThat(noteUpdates).extracting(NoteEntity::getId).containsExactly(201L, 202L, 203L);
        assertThat(noteUpdates.get(0).getParentId()).isEqualTo(200L);
        assertThat(noteUpdates.get(1).getParentId()).isEqualTo(200L);
        assertThat(noteUpdates.get(2).getParentId()).isEqualTo(202L);
        assertThat(noteUpdates.get(1).getContentPlain()).isNull();
        assertThat(noteUpdates.get(2).getContentMd()).contains("/notes/202");
        assertThat(noteUpdates.get(2).getContentPlain()).isEqualTo("See Welcome and /notes/202");
        ArgumentCaptor<NoteRevisionEntity> revision = ArgumentCaptor.forClass(NoteRevisionEntity.class);
        verify(noteRevisionMapper).insert(revision.capture());
        assertThat(revision.getValue().getContentMd()).isEqualTo("See /notes/202");
        assertThat(revision.getValue().getContentPlain()).isEqualTo("See /notes/202");
        assertThat(shares.get(0).getToken()).hasSize(32);
        assertThat(messages.get(0).getConversationId()).isEqualTo(400L);
        assertThat(new ObjectMapper()
                        .readTree(messages.get(0).getMetadataJson())
                        .path("noteId")
                        .asLong())
                .isEqualTo(203L);
        assertThat(new ObjectMapper()
                        .readTree(messages.get(0).getMetadataJson())
                        .has("folderId"))
                .isFalse();
    }

    private DemoWorkspaceSnapshot snapshot() {
        return new DemoWorkspaceSnapshot(
                1,
                List.of(
                        new DemoWorkspaceSnapshot.FolderItem("folder-1", "Guides", null, 0),
                        new DemoWorkspaceSnapshot.FolderItem("folder-2", "Deploy", "folder-1", 0)),
                List.of(new DemoWorkspaceSnapshot.TagItem("tag-20", "Deployment", "#2563eb")),
                List.of(
                        new DemoWorkspaceSnapshot.NoteItem(
                                "note-10",
                                "Welcome",
                                "# Welcome",
                                "Welcome",
                                "folder-1",
                                null,
                                0,
                                false,
                                null,
                                null,
                                null,
                                null,
                                null),
                        new DemoWorkspaceSnapshot.NoteItem(
                                "note-11",
                                "Checklist",
                                "See [Welcome](/notes/10) and /notes/10",
                                "See Welcome and /notes/10",
                                "folder-2",
                                "note-10",
                                0,
                                false,
                                null,
                                null,
                                null,
                                null,
                                null)),
                List.of(new DemoWorkspaceSnapshot.NoteTagItem("note-11", "tag-20")),
                List.of(new DemoWorkspaceSnapshot.RevisionItem(
                        "note-11",
                        1,
                        "Checklist",
                        "See /notes/10",
                        "See /notes/10",
                        "folder-2",
                        "note-10",
                        0,
                        false,
                        null)),
                List.of(new DemoWorkspaceSnapshot.ShareItem("note-11", true, null)),
                List.of(new DemoWorkspaceSnapshot.ConversationItem(
                        "conversation-30", "Deployment help", "active", null, null, null)),
                List.of(new DemoWorkspaceSnapshot.MessageItem(
                        "conversation-30",
                        "assistant",
                        "Open /notes/11",
                        "completed",
                        null,
                        "{\"noteId\":11,\"folderId\":2}",
                        null,
                        null)));
    }

    private void assignNoteIds(NoteMapper mapper, List<NoteEntity> values, AtomicLong ids) {
        when(mapper.insert(any(NoteEntity.class))).thenAnswer(invocation -> {
            NoteEntity entity = invocation.getArgument(0);
            entity.setId(ids.getAndIncrement());
            values.add(entity);
            return 1;
        });
    }

    private void assignTagIds(TagMapper mapper, List<TagEntity> values, AtomicLong ids) {
        when(mapper.insert(any(TagEntity.class))).thenAnswer(invocation -> {
            TagEntity entity = invocation.getArgument(0);
            entity.setId(ids.getAndIncrement());
            values.add(entity);
            return 1;
        });
    }

    private void assignConversationIds(
            AgentConversationMapper mapper, List<AgentConversationEntity> values, AtomicLong ids) {
        when(mapper.insert(any(AgentConversationEntity.class))).thenAnswer(invocation -> {
            AgentConversationEntity entity = invocation.getArgument(0);
            entity.setId(ids.getAndIncrement());
            values.add(entity);
            return 1;
        });
    }
}
