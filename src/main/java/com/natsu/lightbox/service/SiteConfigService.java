package com.natsu.lightbox.service;

import com.natsu.lightbox.entity.SiteConfigEntity;
import com.natsu.lightbox.mapper.SiteConfigMapper;
import com.natsu.lightbox.vo.SiteConfigResponse;
import java.time.LocalDateTime;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SiteConfigService {

    private static final long CONFIG_ID = 1L;

    private final SiteConfigMapper siteConfigMapper;

    public SiteConfigService(SiteConfigMapper siteConfigMapper) {
        this.siteConfigMapper = siteConfigMapper;
    }

    public boolean isRegistrationEnabled() {
        SiteConfigEntity config = siteConfigMapper.selectById(CONFIG_ID);
        return config == null || Boolean.TRUE.equals(config.getRegistrationEnabled());
    }

    public SiteConfigResponse getConfig() {
        SiteConfigEntity config = siteConfigMapper.selectById(CONFIG_ID);
        if (config == null) {
            return new SiteConfigResponse(true, null, null);
        }
        return new SiteConfigResponse(
            Boolean.TRUE.equals(config.getRegistrationEnabled()),
            config.getUpdatedBy(),
            config.getUpdatedAt()
        );
    }

    @Transactional(rollbackFor = Exception.class)
    public SiteConfigResponse updateRegistration(boolean enabled, Long actorUserId) {
        SiteConfigEntity config = siteConfigMapper.selectById(CONFIG_ID);
        if (config == null) {
            config = new SiteConfigEntity();
            config.setId(CONFIG_ID);
            config.setRegistrationEnabled(enabled);
            config.setUpdatedBy(actorUserId);
            config.setUpdatedAt(LocalDateTime.now());
            siteConfigMapper.insert(config);
        } else {
            config.setRegistrationEnabled(enabled);
            config.setUpdatedBy(actorUserId);
            config.setUpdatedAt(LocalDateTime.now());
            siteConfigMapper.updateById(config);
        }
        return new SiteConfigResponse(
            Boolean.TRUE.equals(config.getRegistrationEnabled()),
            config.getUpdatedBy(),
            config.getUpdatedAt()
        );
    }
}
