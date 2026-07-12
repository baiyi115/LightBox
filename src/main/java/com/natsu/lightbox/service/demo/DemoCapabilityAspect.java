package com.natsu.lightbox.service.demo;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.stereotype.Component;

@Aspect
@Component
public class DemoCapabilityAspect {

    private final DemoAccessPolicy accessPolicy;
    private final DemoAiQuotaService aiQuotaService;

    public DemoCapabilityAspect(DemoAccessPolicy accessPolicy,
                                DemoAiQuotaService aiQuotaService) {
        this.accessPolicy = accessPolicy;
        this.aiQuotaService = aiQuotaService;
    }

    @Around("@annotation(requireDemoCapability)")
    public Object around(ProceedingJoinPoint joinPoint,
                         RequireDemoCapability requireDemoCapability) throws Throwable {
        accessPolicy.require(requireDemoCapability.value());
        if (requireDemoCapability.consumeAiQuota()) {
            aiQuotaService.consume();
        }
        return joinPoint.proceed();
    }

    @Around("@within(requireDemoCapability)")
    public Object aroundType(ProceedingJoinPoint joinPoint,
                             RequireDemoCapability requireDemoCapability) throws Throwable {
        accessPolicy.require(requireDemoCapability.value());
        if (requireDemoCapability.consumeAiQuota()) {
            aiQuotaService.consume();
        }
        return joinPoint.proceed();
    }
}
