package com.natsu.lightbox.service.demo;

import com.natsu.lightbox.entity.DemoSessionEntity;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

/**
 * Shares one demo session row within the current request: the JWT filter
 * already loads it to reject a closed session, and the capability aspect used
 * to read the same row again on every demo write. The cache never crosses a
 * request boundary, so expiry and status still come from the database on the
 * next call.
 */
public final class DemoSessionRequestScope {

    private static final String ATTRIBUTE = DemoSessionRequestScope.class.getName();

    private DemoSessionRequestScope() {}

    public static DemoSessionEntity find() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes == null) {
            return null;
        }
        Object cached = attributes.getAttribute(ATTRIBUTE, RequestAttributes.SCOPE_REQUEST);
        return cached instanceof DemoSessionEntity session ? session : null;
    }

    public static void remember(DemoSessionEntity session) {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes != null && session != null) {
            attributes.setAttribute(ATTRIBUTE, session, RequestAttributes.SCOPE_REQUEST);
        }
    }
}
