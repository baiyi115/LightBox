package com.natsu.lightbox.service.maintenance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.natsu.lightbox.entity.AsyncTaskEntity;
import com.natsu.lightbox.entity.OperationLogEntity;
import com.natsu.lightbox.mapper.AsyncTaskMapper;
import com.natsu.lightbox.mapper.OperationLogMapper;
import java.time.LocalDateTime;
import java.util.Collection;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class DataRetentionSchedulerTest {

    @Mock
    private AsyncTaskMapper asyncTaskMapper;

    @Mock
    private OperationLogMapper operationLogMapper;

    private final RetentionProperties properties = new RetentionProperties();
    private DataRetentionScheduler scheduler;

    @BeforeEach
    void setUp() {
        initTableInfo(AsyncTaskEntity.class);
        initTableInfo(OperationLogEntity.class);
        scheduler = new DataRetentionScheduler(asyncTaskMapper, operationLogMapper, properties);
    }

    @Test
    void finishedTasksAreDeletedAfterTheShortWindowAndOnlyWhenTerminal() {
        when(asyncTaskMapper.delete(any())).thenReturn(0);
        LocalDateTime before = LocalDateTime.now().minusDays(properties.getAsyncTaskDays());

        scheduler.purgeFinishedTasks();

        Wrapper<AsyncTaskEntity> wrapper = captureTaskWrapper();
        Collection<Object> values = paramValues(wrapper);
        assertThat(values).contains("SUCCEEDED", "SKIPPED").doesNotContain("DEAD", "PENDING", "RUNNING");
        assertThat(cutoffOf(values)).isBetween(before.minusSeconds(5), LocalDateTime.now());
        assertThat(wrapper.getCustomSqlSegment()).contains("LIMIT 5000");
    }

    @Test
    void deadTasksGetTheirOwnLongerWindow() {
        when(asyncTaskMapper.delete(any())).thenReturn(0);
        LocalDateTime before = LocalDateTime.now().minusDays(properties.getAsyncTaskFailureDays());

        scheduler.purgeDeadTasks();

        Collection<Object> values = paramValues(captureTaskWrapper());
        assertThat(values).contains("DEAD").doesNotContain("SUCCEEDED");
        assertThat(cutoffOf(values)).isBetween(before.minusSeconds(5), LocalDateTime.now());
    }

    @Test
    void deletesRepeatOnlyWhileFullBatchesKeepComing() {
        when(asyncTaskMapper.delete(any())).thenReturn(5000, 5000, 17);

        scheduler.purgeFinishedTasks();

        verify(asyncTaskMapper, times(3)).delete(any());
    }

    @Test
    void operationLogsAreDeletedInBatchesOlderThanTheConfiguredWindow() {
        when(operationLogMapper.delete(any())).thenReturn(0);
        LocalDateTime before = LocalDateTime.now().minusDays(properties.getOperationLogDays());

        scheduler.purgeOperationLogs();

        ArgumentCaptor<Wrapper<OperationLogEntity>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(operationLogMapper).delete(captor.capture());
        assertThat(captor.getValue().getCustomSqlSegment()).contains("LIMIT 5000");
        assertThat(cutoffOf(paramValues(captor.getValue()))).isBetween(before.minusSeconds(5), LocalDateTime.now());
    }

    private void initTableInfo(Class<?> entityType) {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "test");
        assistant.setCurrentNamespace(entityType.getName());
        TableInfoHelper.initTableInfo(assistant, entityType);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private Wrapper<AsyncTaskEntity> captureTaskWrapper() {
        ArgumentCaptor<Wrapper<AsyncTaskEntity>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(asyncTaskMapper).delete(captor.capture());
        return captor.getValue();
    }

    /** Conditions register their bound values only once the SQL segment is rendered. */
    @SuppressWarnings("rawtypes")
    private static Collection<Object> paramValues(Wrapper<?> wrapper) {
        wrapper.getSqlSegment();
        return ((AbstractWrapper) wrapper).getParamNameValuePairs().values();
    }

    private static LocalDateTime cutoffOf(Collection<Object> values) {
        return values.stream()
                .filter(LocalDateTime.class::isInstance)
                .map(LocalDateTime.class::cast)
                .findFirst()
                .orElseThrow();
    }
}
