package com.natsu.lightbox.service.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.entity.DemoSessionEntity;
import com.natsu.lightbox.mapper.AgentConversationMapper;
import com.natsu.lightbox.mapper.DemoSessionMapper;
import com.natsu.lightbox.mapper.FolderMapper;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.mapper.OperationLogMapper;
import com.natsu.lightbox.mapper.TagMapper;
import com.natsu.lightbox.mapper.UserMapper;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class DemoWorkspaceDataCleanerTest {

    @Mock private NoteMapper noteMapper;
    @Mock private FolderMapper folderMapper;
    @Mock private TagMapper tagMapper;
    @Mock private AgentConversationMapper conversationMapper;
    @Mock private OperationLogMapper operationLogMapper;
    @Mock private DemoSessionMapper demoSessionMapper;
    @Mock private UserMapper userMapper;
    @Mock private DemoResources resources;

    private DemoWorkspaceDataCleaner cleaner;

    @BeforeEach
    void setUp() {
        cleaner = new DemoWorkspaceDataCleaner(
            noteMapper, folderMapper, tagMapper, conversationMapper,
            operationLogMapper, demoSessionMapper, userMapper, resources);
    }

    @Test
    void deleteSessionShouldDeleteWorkspaceRootsBeforeSessionUser() {
        DemoSessionEntity session = new DemoSessionEntity();
        session.setId("session-1");
        session.setUserId(10L);
        when(demoSessionMapper.lockForCleanup("session-1")).thenReturn(session);
        when(noteMapper.selectIdsByUserId(10L)).thenReturn(List.of(100L, 101L));

        DemoCleanupTarget target = cleaner.deleteSession("session-1");

        verify(resources).queueCurrentImages(10L);
        assertThat(target.userId()).isEqualTo(10L);
        assertThat(target.noteIds()).containsExactly(100L, 101L);
        InOrder order = inOrder(conversationMapper, noteMapper, folderMapper, tagMapper,
            operationLogMapper, demoSessionMapper, userMapper, resources);
        order.verify(conversationMapper).delete(any());
        order.verify(noteMapper).delete(any());
        order.verify(folderMapper).delete(any());
        order.verify(tagMapper).delete(any());
        order.verify(operationLogMapper).delete(any());
        order.verify(demoSessionMapper).deleteById("session-1");
        order.verify(userMapper).deleteById(10L);
    }

    @Test
    void deleteSessionShouldBeIdempotentWhenSessionIsMissing() {
        when(demoSessionMapper.lockForCleanup("missing")).thenReturn(null);

        assertThat(cleaner.deleteSession("missing")).isNull();

        verify(userMapper, org.mockito.Mockito.never()).deleteById(any(Long.class));
    }
}
