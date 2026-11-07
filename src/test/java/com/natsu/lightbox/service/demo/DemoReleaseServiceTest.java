package com.natsu.lightbox.service.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.entity.DemoConfigEntity;
import com.natsu.lightbox.entity.DemoReleaseEntity;
import com.natsu.lightbox.mapper.DemoConfigMapper;
import com.natsu.lightbox.mapper.DemoReleaseMapper;
import com.natsu.lightbox.vo.DemoReleaseResponse;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class DemoReleaseServiceTest {

    @Mock
    private DemoConfigMapper demoConfigMapper;

    @Mock
    private DemoReleaseMapper demoReleaseMapper;

    @Mock
    private DemoSnapshotAssembler snapshotAssembler;

    @Mock
    private DemoResources resources;

    @Mock
    private DemoWorkspacePoolService poolService;

    private DemoReleaseService demoReleaseService;

    @BeforeEach
    void setUp() {
        demoReleaseService = new DemoReleaseService(
                demoConfigMapper,
                demoReleaseMapper,
                snapshotAssembler,
                new DemoSnapshotCodec(new ObjectMapper().findAndRegisterModules()),
                resources,
                poolService);
    }

    @Test
    void publishShouldArchiveCurrentReleaseAndSwitchPublishedPointer() {
        DemoConfigEntity config = config(10L, 3L);
        DemoReleaseEntity current = release(3L, 1, "PUBLISHED");
        DemoReleaseEntity latest = release(3L, 1, "PUBLISHED");
        DemoWorkspaceSnapshot snapshot = emptySnapshot();
        when(resources.prepare(snapshot, 10L, true)).thenReturn(snapshot);
        when(demoConfigMapper.selectById(1L)).thenReturn(config);
        when(demoReleaseMapper.selectById(3L)).thenReturn(current);
        when(demoReleaseMapper.selectOne(any())).thenReturn(latest);
        when(snapshotAssembler.capture(10L)).thenReturn(snapshot);
        when(demoReleaseMapper.insert(any(DemoReleaseEntity.class))).thenAnswer(invocation -> {
            DemoReleaseEntity entity = invocation.getArgument(0);
            entity.setId(4L);
            return 1;
        });

        DemoReleaseResponse response = demoReleaseService.publish(7L);

        assertThat(current.getStatus()).isEqualTo("ARCHIVED");
        assertThat(config.getPublishedReleaseId()).isEqualTo(4L);
        ArgumentCaptor<DemoReleaseEntity> captor = ArgumentCaptor.forClass(DemoReleaseEntity.class);
        verify(demoReleaseMapper).insert(captor.capture());
        assertThat(captor.getValue().getVersion()).isEqualTo(2);
        assertThat(captor.getValue().getSnapshotJson()).isNotBlank();
        assertThat(captor.getValue().getChecksum()).hasSize(64);
        assertThat(response.id()).isEqualTo(4L);
        assertThat(response.version()).isEqualTo(2);
    }

    @Test
    void publishShouldRejectWhenTemplateWorkspaceDoesNotExist() {
        when(demoConfigMapper.selectById(1L)).thenReturn(config(null, null));

        assertThatThrownBy(() -> demoReleaseService.publish(7L))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Demo template workspace has not been created");
    }

    private DemoConfigEntity config(Long templateUserId, Long releaseId) {
        DemoConfigEntity config = new DemoConfigEntity();
        config.setId(1L);
        config.setTemplateUserId(templateUserId);
        config.setPublishedReleaseId(releaseId);
        return config;
    }

    private DemoReleaseEntity release(Long id, int version, String status) {
        DemoReleaseEntity entity = new DemoReleaseEntity();
        entity.setId(id);
        entity.setVersion(version);
        entity.setStatus(status);
        return entity;
    }

    private DemoWorkspaceSnapshot emptySnapshot() {
        return new DemoWorkspaceSnapshot(
                1, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
    }
}
