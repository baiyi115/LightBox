package com.natsu.lightbox.service.demo;

import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.entity.DemoSessionEntity;
import com.natsu.lightbox.mapper.DemoSessionMapper;
import com.natsu.lightbox.vo.DemoPreviewCodeResponse;
import com.natsu.lightbox.vo.DemoPreviewSessionResponse;
import com.natsu.lightbox.vo.DemoSessionResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

@Service
public class DemoPreviewCodeService {

    private static final Duration CODE_TTL = Duration.ofMinutes(5);
    private static final String KEY_PREFIX = "lightbox:demo:preview:";
    /**
     * Which admin exchanged the code. Kept for the lifetime of the preview so a
     * reload during the clone can still pick the session up and receive a token.
     */
    private static final String SESSION_ACTOR_PREFIX = KEY_PREFIX + "session:";
    /** GET+DEL for Redis before 6.2 (GETDEL not available). */
    private static final DefaultRedisScript<String> GET_AND_DELETE = new DefaultRedisScript<>(
            """
            local v = redis.call('GET', KEYS[1])
            if v then
              redis.call('DEL', KEYS[1])
            end
            return v
            """,
            String.class);

    private final StringRedisTemplate redisTemplate;
    private final DemoSessionService demoSessionService;
    private final DemoSessionMapper demoSessionMapper;
    private final DemoWorkspacePoolService poolService;

    public DemoPreviewCodeService(
            StringRedisTemplate redisTemplate,
            DemoSessionService demoSessionService,
            DemoSessionMapper demoSessionMapper,
            DemoWorkspacePoolService poolService) {
        this.redisTemplate = redisTemplate;
        this.demoSessionService = demoSessionService;
        this.demoSessionMapper = demoSessionMapper;
        this.poolService = poolService;
    }

    public DemoPreviewCodeResponse create(Long actorUserId) {
        if (actorUserId == null) {
            throw new BusinessException(ResultCode.UNAUTHORIZED, "Authentication required");
        }
        String code = UUID.randomUUID().toString().replace("-", "");
        redisTemplate.opsForValue().set(KEY_PREFIX + code, String.valueOf(actorUserId), CODE_TTL);
        return new DemoPreviewCodeResponse(code, LocalDateTime.now().plus(CODE_TTL));
    }

    /**
     * Consumes the code and queues the clone, answering at once with a session
     * that is still PREPARING. The client polls {@link #status(String)}.
     */
    public DemoPreviewSessionResponse exchange(String code, String clientIp) {
        if (!StringUtils.hasText(code)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "Preview code is invalid or expired");
        }
        String actor = redisTemplate.execute(GET_AND_DELETE, Collections.singletonList(KEY_PREFIX + code.trim()));
        if (actor == null || actor.isBlank()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "Preview code is invalid or expired");
        }
        DemoPreviewSessionResponse prepared = poolService.schedulePreview(clientIp);
        Duration ttl = Duration.between(LocalDateTime.now(), prepared.expiresAt());
        redisTemplate
                .opsForValue()
                .set(SESSION_ACTOR_PREFIX + prepared.sessionId(), actor, ttl.isNegative() ? CODE_TTL : ttl);
        return prepared;
    }

    /** Answers PREPARING until the clone lands, then hands out the session token. */
    public DemoPreviewSessionResponse status(String sessionId) {
        if (!StringUtils.hasText(sessionId)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "Preview session is invalid or expired");
        }
        String actor = redisTemplate.opsForValue().get(SESSION_ACTOR_PREFIX + sessionId);
        if (actor == null || actor.isBlank()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "Preview session is invalid or expired");
        }
        DemoSessionEntity session = demoSessionMapper.selectById(sessionId);
        if (session == null || !"PREVIEW".equals(session.getType())) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "Preview session is invalid or expired");
        }
        if (!"ACTIVE".equals(session.getStatus())) {
            return DemoPreviewSessionResponse.preparing(session.getId(), session.getExpiresAt());
        }
        DemoSessionResponse issued = demoSessionService.issuePreviewToken(session, Long.valueOf(actor));
        return new DemoPreviewSessionResponse(
                sessionId,
                DemoPreviewSessionResponse.ACTIVE,
                issued.expiresAt(),
                issued.accessToken(),
                issued.tokenType(),
                issued.defaultNoteId(),
                issued.aiQuota(),
                issued.capabilities());
    }
}
