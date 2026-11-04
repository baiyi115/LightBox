package com.natsu.lightbox.service.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.aspectj.lang.ProceedingJoinPoint;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class DemoCapabilityAspectTest {

    @Mock
    private DemoAccessPolicy accessPolicy;

    @Mock
    private DemoAiQuotaService aiQuotaService;

    @Mock
    private ProceedingJoinPoint joinPoint;

    @Mock
    private RequireDemoCapability annotation;

    @Test
    void aroundShouldCheckCapabilityBeforeInvokingController() throws Throwable {
        when(annotation.value()).thenReturn(DemoCapability.NOTE_EDIT);
        when(annotation.consumeAiQuota()).thenReturn(true);
        when(joinPoint.proceed()).thenReturn("ok");

        Object result = new DemoCapabilityAspect(accessPolicy, aiQuotaService).around(joinPoint, annotation);

        verify(accessPolicy).require(DemoCapability.NOTE_EDIT);
        verify(aiQuotaService).consume();
        verify(joinPoint).proceed();
        assertThat(result).isEqualTo("ok");
    }
}
