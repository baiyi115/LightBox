package com.natsu.lightbox.service.agent;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.natsu.lightbox.entity.AgentRunEventEntity;
import com.natsu.lightbox.mapper.AgentRunEventMapper;
import com.natsu.lightbox.service.ai.AiProperties;
import java.time.LocalDateTime;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * agent_run_event is the highest-volume agent table; without a retention pass it
 * grows linearly with usage. Conversation messages and run records are kept —
 * they are either user-visible history or small audit rows.
 */
@Slf4j
@Component
public class AgentRunEventCleanupScheduler {

    private final AgentRunEventMapper runEventMapper;
    private final AiProperties aiProperties;

    public AgentRunEventCleanupScheduler(AgentRunEventMapper runEventMapper, AiProperties aiProperties) {
        this.runEventMapper = runEventMapper;
        this.aiProperties = aiProperties;
    }

    @Scheduled(cron = "0 30 3 * * *")
    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public void purgeExpiredRunEvents() {
        int retentionDays = Math.max(1, aiProperties.getRetention().getAgentEventDays());
        LocalDateTime cutoff = LocalDateTime.now().minusDays(retentionDays);
        runEventMapper.markExpiredHistoriesIncomplete(cutoff);
        int deleted = runEventMapper.delete(
                new LambdaQueryWrapper<AgentRunEventEntity>().lt(AgentRunEventEntity::getCreatedAt, cutoff));
        if (deleted > 0) {
            log.info("Purged {} agent run events created before {}", deleted, cutoff);
        }
    }
}
