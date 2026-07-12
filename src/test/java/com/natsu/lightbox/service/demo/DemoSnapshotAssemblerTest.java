package com.natsu.lightbox.service.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.entity.FolderEntity;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.entity.NoteRevisionEntity;
import com.natsu.lightbox.entity.NoteShareEntity;
import com.natsu.lightbox.entity.NoteTagEntity;
import com.natsu.lightbox.entity.TagEntity;
import com.natsu.lightbox.mapper.AgentConversationMapper;
import com.natsu.lightbox.mapper.AgentMessageMapper;
import com.natsu.lightbox.mapper.FolderMapper;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.mapper.NoteRevisionMapper;
import com.natsu.lightbox.mapper.NoteShareMapper;
import com.natsu.lightbox.mapper.NoteTagMapper;
import com.natsu.lightbox.mapper.TagMapper;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class DemoSnapshotAssemblerTest {

    @Mock private FolderMapper folderMapper;
    @Mock private NoteMapper noteMapper;
    @Mock private TagMapper tagMapper;
    @Mock private NoteTagMapper noteTagMapper;
    @Mock private NoteRevisionMapper noteRevisionMapper;
    @Mock private NoteShareMapper noteShareMapper;
    @Mock private AgentConversationMapper conversationMapper;
    @Mock private AgentMessageMapper messageMapper;

    private DemoSnapshotAssembler assembler;

    @BeforeEach
    void setUp() {
        assembler = new DemoSnapshotAssembler(
            folderMapper, noteMapper, tagMapper, noteTagMapper,
            noteRevisionMapper, noteShareMapper, conversationMapper, messageMapper);
    }

    @Test
    void captureShouldReplaceDatabaseRelationsWithLogicalKeys() {
        FolderEntity rootFolder = folder(1L, null, "Guides");
        FolderEntity childFolder = folder(2L, 1L, "Deploy");
        NoteEntity parentNote = note(10L, null, 1L, "Welcome");
        NoteEntity childNote = note(11L, 10L, 2L, "VPS checklist");
        TagEntity tag = tag(20L, "Deployment");
        NoteTagEntity noteTag = new NoteTagEntity();
        noteTag.setNoteId(11L);
        noteTag.setTagId(20L);
        NoteRevisionEntity revision = new NoteRevisionEntity();
        revision.setNoteId(11L);
        revision.setVersionNo(1);
        revision.setTitle("VPS checklist");
        revision.setFolderId(2L);
        revision.setParentId(10L);
        NoteShareEntity share = new NoteShareEntity();
        share.setNoteId(11L);
        share.setToken("must-not-be-published");
        share.setEnabled(true);

        when(folderMapper.selectList(any())).thenReturn(List.of(rootFolder, childFolder));
        when(noteMapper.selectList(any())).thenReturn(List.of(parentNote, childNote));
        when(tagMapper.selectList(any())).thenReturn(List.of(tag));
        when(noteTagMapper.selectList(any())).thenReturn(List.of(noteTag));
        when(noteRevisionMapper.selectList(any())).thenReturn(List.of(revision));
        when(noteShareMapper.selectList(any())).thenReturn(List.of(share));
        when(conversationMapper.selectList(any())).thenReturn(List.of());

        DemoWorkspaceSnapshot snapshot = assembler.capture(7L);

        assertThat(snapshot.folders()).extracting(DemoWorkspaceSnapshot.FolderItem::parentKey)
            .containsExactly(null, "folder-1");
        assertThat(snapshot.notes()).extracting(DemoWorkspaceSnapshot.NoteItem::parentKey)
            .containsExactly(null, "note-10");
        assertThat(snapshot.notes()).extracting(DemoWorkspaceSnapshot.NoteItem::folderKey)
            .containsExactly("folder-1", "folder-2");
        assertThat(snapshot.noteTags().get(0).noteKey()).isEqualTo("note-11");
        assertThat(snapshot.noteTags().get(0).tagKey()).isEqualTo("tag-20");
        assertThat(snapshot.revisions().get(0).parentKey()).isEqualTo("note-10");
        assertThat(snapshot.shares().get(0).noteKey()).isEqualTo("note-11");
        assertThat(snapshot.shares().get(0).enabled()).isTrue();
        assertThat(snapshot.shares().get(0).getClass().getDeclaredFields())
            .extracting(java.lang.reflect.Field::getName)
            .doesNotContain("token", "userId", "noteId");
    }

    private FolderEntity folder(Long id, Long parentId, String name) {
        FolderEntity entity = new FolderEntity();
        entity.setId(id);
        entity.setParentId(parentId);
        entity.setName(name);
        entity.setSortOrder(0);
        return entity;
    }

    private NoteEntity note(Long id, Long parentId, Long folderId, String title) {
        NoteEntity entity = new NoteEntity();
        entity.setId(id);
        entity.setParentId(parentId);
        entity.setFolderId(folderId);
        entity.setTitle(title);
        entity.setContentMd("# " + title);
        entity.setContentPlain(title);
        entity.setSortOrder(0);
        entity.setPinned(false);
        return entity;
    }

    private TagEntity tag(Long id, String name) {
        TagEntity entity = new TagEntity();
        entity.setId(id);
        entity.setName(name);
        entity.setColor("#2563eb");
        return entity;
    }
}
