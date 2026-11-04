package com.natsu.lightbox.common.aop;

import com.natsu.lightbox.common.ClientIpResolver;
import com.natsu.lightbox.entity.OperationLogEntity;
import com.natsu.lightbox.mapper.OperationLogMapper;
import com.natsu.lightbox.security.SecurityUtils;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDateTime;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@Slf4j
@Aspect
@Component
public class OperationLogAspect {

    private final OperationLogMapper operationLogMapper;
    private final ClientIpResolver clientIpResolver;

    public OperationLogAspect(OperationLogMapper operationLogMapper, ClientIpResolver clientIpResolver) {
        this.operationLogMapper = operationLogMapper;
        this.clientIpResolver = clientIpResolver;
    }

    @Around("@annotation(operationLog)")
    public Object around(ProceedingJoinPoint joinPoint, OperationLog operationLog) throws Throwable {
        long start = System.currentTimeMillis();
        try {
            return joinPoint.proceed();
        } finally {
            long cost = System.currentTimeMillis() - start;
            HttpServletRequest request = getCurrentRequest();
            saveLog(operationLog, request);
            if (request != null) {
                log.info(
                        "operationLog module={}, operationType={}, uri={}, method={}, cost={}ms, description={}",
                        operationLog.module(),
                        operationLog.operationType(),
                        request.getRequestURI(),
                        request.getMethod(),
                        cost,
                        operationLog.description());
            } else {
                log.info(
                        "operationLog module={}, operationType={}, cost={}ms, description={}",
                        operationLog.module(),
                        operationLog.operationType(),
                        cost,
                        operationLog.description());
            }
        }
    }

    private void saveLog(OperationLog operationLog, HttpServletRequest request) {
        try {
            OperationLogEntity entity = new OperationLogEntity();
            Long subjectUserId = resolveSubjectUserId();
            entity.setUserId(subjectUserId);
            entity.setActorUserId(resolveActorUserId());
            entity.setSubjectUserId(subjectUserId);
            entity.setDemoSessionId(resolveDemoSessionId());
            entity.setModule(operationLog.module());
            entity.setOperationType(operationLog.operationType());
            entity.setDescription(operationLog.description());
            entity.setCreatedAt(LocalDateTime.now());
            if (request != null) {
                entity.setRequestUri(request.getRequestURI());
                entity.setRequestMethod(request.getMethod());
                entity.setIp(clientIpResolver.resolve(request));
            }
            operationLogMapper.insert(entity);
        } catch (Exception ex) {
            log.warn("Failed to persist operation log", ex);
        }
    }

    private HttpServletRequest getCurrentRequest() {
        RequestAttributes requestAttributes = RequestContextHolder.getRequestAttributes();
        if (requestAttributes instanceof ServletRequestAttributes servletRequestAttributes) {
            return servletRequestAttributes.getRequest();
        }
        return null;
    }

    private Long resolveSubjectUserId() {
        try {
            return SecurityUtils.getCurrentUserId();
        } catch (Exception ex) {
            return null;
        }
    }

    private Long resolveActorUserId() {
        try {
            return SecurityUtils.getActorUserId();
        } catch (Exception ex) {
            return null;
        }
    }

    private String resolveDemoSessionId() {
        try {
            return SecurityUtils.getDemoSessionId();
        } catch (Exception ex) {
            return null;
        }
    }
}
