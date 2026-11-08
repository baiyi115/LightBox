package com.natsu.lightbox.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.entity.NoteLinkEntity;
import com.natsu.lightbox.mapper.NoteLinkMapper;
import com.natsu.lightbox.mapper.NoteMapper;
import java.util.List;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class NoteLinkServiceTest {

    @Mock
    private NoteLinkMapper noteLinkMapper;

    @Mock
    private NoteMapper noteMapper;

    private NoteLinkService noteLinkService;

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, NoteEntity.class);
        TableInfoHelper.initTableInfo(assistant, NoteLinkEntity.class);
    }

    @BeforeEach
    void setUp() {
        noteLinkService = new NoteLinkService(noteLinkMapper, noteMapper);
    }

    @Test
    void replaceLinksShouldResolvePathsAndWikiTitlesAndIgnoreCode() {
        when(noteMapper.selectList(any())).thenReturn(List.of(note(2L))).thenReturn(List.of(note(3L)));

        noteLinkService.replaceLinks(
                1L,
                7L,
                "See /notes/2 and [[Spring Boot]]; /notes/2 again. `[[Inline code]]`\n```\n/notes/9\n```\n"
                        + "/notes/1");

        ArgumentCaptor<List<NoteLinkEntity>> captor = ArgumentCaptor.forClass(List.class);
        verify(noteLinkMapper).insertBatch(captor.capture());
        assertThat(captor.getValue()).extracting(NoteLinkEntity::getTargetId).containsExactly(2L, 3L);
        assertThat(captor.getValue()).allSatisfy(link -> {
            assertThat(link.getSourceId()).isEqualTo(1L);
            assertThat(link.getUserId()).isEqualTo(7L);
        });
    }

    @Test
    void replaceLinksShouldSkipWhenContentHasNoLinks() {
        noteLinkService.replaceLinks(1L, 7L, "plain text");

        verify(noteLinkMapper, never()).insertBatch(any());
    }

    @Test
    void rebuildForUserShouldReplaceEveryEdgeForTheWorkspace() {
        NoteEntity source = note(1L);
        source.setContentMd("See /notes/2");
        NoteEntity target = note(2L);
        when(noteMapper.selectList(any())).thenReturn(List.of(source, target));

        noteLinkService.rebuildForUser(7L);

        verify(noteLinkMapper).delete(any());
        ArgumentCaptor<List<NoteLinkEntity>> captor = ArgumentCaptor.forClass(List.class);
        verify(noteLinkMapper).insertBatch(captor.capture());
        assertThat(captor.getValue()).extracting(NoteLinkEntity::getTargetId).containsExactly(2L);
    }

    @Test
    void stripCodeShouldRemoveFencedAndInlineBlocks() {
        assertThat(NoteLinkService.stripCode("a `[[x]]` b\n```\n[[y]]\n```\n[[z]]"))
                .doesNotContain("[[x]]", "[[y]]")
                .contains("[[z]]");
    }

    private static NoteEntity note(Long id) {
        NoteEntity note = new NoteEntity();
        note.setId(id);
        return note;
    }
}
