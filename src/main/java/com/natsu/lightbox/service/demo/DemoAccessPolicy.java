package com.natsu.lightbox.service.demo;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.entity.DemoSessionEntity;
import com.natsu.lightbox.mapper.DemoSessionMapper;
import com.natsu.lightbox.security.AuthTokenType;
import com.natsu.lightbox.security.LoginUser;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.security.UserAccountType;
import java.time.LocalDateTime;
import java.util.Map;
import org.springframework.stereotype.Service;

@Service
public class DemoAccessPolicy {

    private static final TypeReference<Map<String, Boolean>> CAPABILITIES_TYPE = new TypeReference<>() {};

    private final DemoSessionMapper demoSessionMapper;
    private final ObjectMapper objectMapper;

    public DemoAccessPolicy(DemoSessionMapper demoSessionMapper, ObjectMapper objectMapper) {
        this.demoSessionMapper = demoSessionMapper;
        this.objectMapper = objectMapper;
    }

    public boolean isIsolatedWorkspace() {
        try {
            UserAccountType accountType = SecurityUtils.getLoginUser().getAccountType();
            return accountType == UserAccountType.DEMO_TEMPLATE || accountType == UserAccountType.DEMO_SESSION;
        } catch (BusinessException ex) {
            return false;
        }
    }

    public void require(DemoCapability capability) {
        LoginUser loginUser = SecurityUtils.getLoginUser();
        if (loginUser.getAccountType() != UserAccountType.DEMO_SESSION) {
            return;
        }
        DemoSessionEntity session = requireActiveSession(loginUser);
        if (!Boolean.TRUE.equals(readCapabilities(session.getCapabilitiesJson()).get(capability.name()))) {
            throw new BusinessException(ResultCode.FORBIDDEN, "This action is disabled in the Demo");
        }
    }

    public DemoSessionEntity requireActiveSession() {
        return requireActiveSession(SecurityUtils.getLoginUser());
    }

    private DemoSessionEntity requireActiveSession(LoginUser loginUser) {
        if (loginUser.getTokenType() != AuthTokenType.DEMO
                || loginUser.getDemoSessionId() == null
                || loginUser.getDemoSessionId().isBlank()) {
            throw new BusinessException(ResultCode.UNAUTHORIZED, "Invalid Demo session");
        }
        DemoSessionEntity session = DemoSessionRequestScope.find();
        if (session == null) {
            session = demoSessionMapper.selectById(loginUser.getDemoSessionId());
            DemoSessionRequestScope.remember(session);
        }
        if (session == null || !"ACTIVE".equals(session.getStatus())) {
            throw new BusinessException(ResultCode.UNAUTHORIZED, "Demo session is no longer active");
        }
        if (session.getExpiresAt() == null || !session.getExpiresAt().isAfter(LocalDateTime.now())) {
            throw new BusinessException(ResultCode.UNAUTHORIZED, "Demo session has expired");
        }
        if (!loginUser.getUserId().equals(session.getUserId())) {
            throw new BusinessException(ResultCode.UNAUTHORIZED, "Invalid Demo session");
        }
        return session;
    }

    private Map<String, Boolean> readCapabilities(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json, CAPABILITIES_TYPE);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Invalid Demo capabilities", ex);
        }
    }
}
