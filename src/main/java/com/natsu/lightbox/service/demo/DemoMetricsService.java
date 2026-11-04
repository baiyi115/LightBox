package com.natsu.lightbox.service.demo;

import com.natsu.lightbox.entity.DemoConfigEntity;
import com.natsu.lightbox.mapper.DemoConfigMapper;
import com.natsu.lightbox.vo.DemoMetricsResponse;
import org.springframework.stereotype.Service;

@Service
public class DemoMetricsService {

    private static final long CONFIG_ID = 1L;

    private final DemoConfigMapper demoConfigMapper;
    private final DemoSessionLifecycleService lifecycleService;
    private final DemoAiQuotaService aiQuotaService;

    public DemoMetricsService(
            DemoConfigMapper demoConfigMapper,
            DemoSessionLifecycleService lifecycleService,
            DemoAiQuotaService aiQuotaService) {
        this.demoConfigMapper = demoConfigMapper;
        this.lifecycleService = lifecycleService;
        this.aiQuotaService = aiQuotaService;
    }

    public DemoMetricsResponse metrics() {
        DemoConfigEntity config = demoConfigMapper.selectById(CONFIG_ID);
        if (config == null) {
            throw new IllegalStateException("Demo configuration is missing");
        }
        return new DemoMetricsResponse(
                Boolean.TRUE.equals(config.getEnabled()),
                config.getPublishedReleaseId(),
                lifecycleService.countActiveSessions(),
                lifecycleService.countActiveSessions("PUBLIC"),
                lifecycleService.countActiveSessions("PREVIEW"),
                config.getMaxActiveSessions() == null ? 0 : config.getMaxActiveSessions(),
                config.getDailyAiQuota() == null ? 0 : config.getDailyAiQuota(),
                aiQuotaService.dailyUsed());
    }
}
