package com.natsu.lightbox.service.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.mapper.AgentConversationMapper;
import com.natsu.lightbox.mapper.AgentMessageMapper;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.mapper.NoteRevisionMapper;
import com.natsu.lightbox.mapper.NoteShareMapper;
import com.natsu.lightbox.mapper.NoteTagMapper;
import com.natsu.lightbox.mapper.TagMapper;
import com.natsu.lightbox.service.NoteLinkService;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class DemoWorkspaceResetterTest {

    private static final LocalDateTime CLONED_AT = LocalDateTime.of(2026, 11, 1, 9, 0);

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
    private NoteLinkService noteLinkService;

    @Mock
    private DemoResources resources;

    private DemoWorkspaceResetter resetter;

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, NoteEntity.class);
        TableInfoHelper.initTableInfo(assistant, com.natsu.lightbox.entity.TagEntity.class);
        TableInfoHelper.initTableInfo(assistant, com.natsu.lightbox.entity.NoteShareEntity.class);
        TableInfoHelper.initTableInfo(assistant, com.natsu.lightbox.entity.NoteRevisionEntity.class);
        TableInfoHelper.initTableInfo(assistant, com.natsu.lightbox.entity.AgentConversationEntity.class);
    }

    @BeforeEach
    void setUp() {
        resetter = new DemoWorkspaceResetter(
                noteMapper,
                tagMapper,
                noteTagMapper,
                noteRevisionMapper,
                noteShareMapper,
                conversationMapper,
                messageMapper,
                new DemoReferenceRewriter(new ObjectMapper()),
                noteLinkService,
                resources);
    }

    @Test
    void restoreShouldRewriteEditedPageAndDropVisitorPage() {
        DemoWorkspaceSnapshot snapshot = snapshotWithOneNote();
        DemoWorkspaceBaseline baseline = new DemoWorkspaceBaseline(Map.of("note-1", 101L), Map.of(), Map.of());
        NoteEntity edited = note(101L, "Doc", "edited", "edited");
        NoteEntity visitorPage = note(202L, "Mine", "visitor wrote this", "visitor wrote this");
        when(resources.applyReplacements(snapshot, Map.of())).thenReturn(snapshot);
        when(noteMapper.selectList(any())).thenReturn(List.of(edited, visitorPage));
        when(noteMapper.selectCount(any())).thenReturn(1L);

        resetter.restore(10L, snapshot, baseline, CLONED_AT);

        ArgumentCaptor<NoteEntity> restored = ArgumentCaptor.forClass(NoteEntity.class);
        verify(noteMapper).restoreFromBaseline(restored.capture());
        assertThat(restored.getValue().getId()).isEqualTo(101L);
        assertThat(restored.getValue().getContentMd()).isEqualTo("original");
        verify(noteMapper).deleteById(202L);
        verify(noteLinkService).replaceLinks(101L, 10L, "original");
        verify(noteTagMapper).deleteByNoteOwner(10L);
        verify(noteRevisionMapper).delete(any());
        verify(noteShareMapper).delete(any());
        verify(conversationMapper).delete(any());
    }

    @Test
    void restoreShouldRecreatePurgedPageUnderItsOriginalId() {
        DemoWorkspaceSnapshot snapshot = snapshotWithOneNote();
        DemoWorkspaceBaseline baseline = new DemoWorkspaceBaseline(Map.of("note-1", 101L), Map.of(), Map.of());
        when(resources.applyReplacements(snapshot, Map.of())).thenReturn(snapshot);
        when(noteMapper.selectList(any())).thenReturn(List.of());
        when(noteMapper.selectCount(any())).thenReturn(1L);

        resetter.restore(10L, snapshot, baseline, CLONED_AT);

        ArgumentCaptor<NoteEntity> inserted = ArgumentCaptor.forClass(NoteEntity.class);
        verify(noteMapper).insertWithId(inserted.capture());
        assertThat(inserted.getValue().getId()).isEqualTo(101L);
        assertThat(inserted.getValue().getContentMd()).isEqualTo("original");
        verify(noteLinkService).replaceLinks(101L, 10L, "original");
    }

    @Test
    void restoreShouldLeaveUntouchedPageAlone() {
        DemoWorkspaceSnapshot snapshot = snapshotWithOneNote();
        DemoWorkspaceBaseline baseline = new DemoWorkspaceBaseline(Map.of("note-1", 101L), Map.of(), Map.of());
        when(resources.applyReplacements(snapshot, Map.of())).thenReturn(snapshot);
        when(noteMapper.selectList(any())).thenReturn(List.of(note(101L, "Doc", "original", "original plain")));
        when(noteMapper.selectCount(any())).thenReturn(1L);

        int touched = resetter.restore(10L, snapshot, baseline, CLONED_AT);

        assertThat(touched).isZero();
        verify(noteMapper, org.mockito.Mockito.never()).restoreFromBaseline(any());
        verify(noteMapper, org.mockito.Mockito.never()).insertWithId(any());
        verify(noteLinkService, org.mockito.Mockito.never()).replaceLinks(eq(101L), any(), any());
    }

    @Test
    void restoreShouldFailWhenTheBaselineLostAPage() {
        DemoWorkspaceSnapshot snapshot = snapshotWithOneNote();
        DemoWorkspaceBaseline baseline = new DemoWorkspaceBaseline(Map.of(), Map.of(), Map.of());
        when(resources.applyReplacements(snapshot, Map.of())).thenReturn(snapshot);

        assertThatThrownBy(() -> resetter.restore(10L, snapshot, baseline, CLONED_AT))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("note-1");
    }

    private DemoWorkspaceSnapshot snapshotWithOneNote() {
        return new DemoWorkspaceSnapshot(
                2,
                List.of(),
                List.of(),
                List.of(new DemoWorkspaceSnapshot.NoteItem(
                        "note-1",
                        "Doc",
                        "original",
                        "original plain",
                        null,
                        null,
                        0,
                        false,
                        null,
                        CLONED_AT,
                        CLONED_AT,
                        null,
                        null)),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of());
    }

    private NoteEntity note(Long id, String title, String contentMd, String contentPlain) {
        NoteEntity note = new NoteEntity();
        note.setId(id);
        note.setUserId(10L);
        note.setTitle(title);
        note.setContentMd(contentMd);
        note.setContentPlain(contentPlain);
        note.setSortOrder(0);
        note.setPinned(false);
        note.setUpdatedAt(CLONED_AT);
        return note;
    }
}
