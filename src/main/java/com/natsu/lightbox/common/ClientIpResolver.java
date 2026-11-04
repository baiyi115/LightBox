package com.natsu.lightbox.common;

import com.natsu.lightbox.security.ClientIpProperties;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.security.web.util.matcher.IpAddressMatcher;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Single source of truth for client IP resolution.
 *
 * <p>X-Forwarded-For / X-Real-IP are only consulted when the request arrives from a
 * configured trusted proxy; otherwise the socket remote address is used, so clients
 * cannot forge the headers to evade rate limiting, brute-force locks, or audit logs.</p>
 */
@Component
public class ClientIpResolver {

    private static final String UNKNOWN = "unknown";
    private static final Pattern SAFE_IP_PATTERN = Pattern.compile("^[a-fA-F0-9:.]+$");

    private final List<IpAddressMatcher> trustedProxyMatchers;

    public ClientIpResolver(ClientIpProperties properties) {
        this.trustedProxyMatchers = properties.getTrustedProxies().stream()
                .map(String::trim)
                .filter(StringUtils::hasText)
                .map(IpAddressMatcher::new)
                .toList();
    }

    public String resolve(HttpServletRequest request) {
        String remoteAddr = request.getRemoteAddr();
        if (!isValidIp(remoteAddr)) {
            return UNKNOWN;
        }
        if (!isTrustedProxy(remoteAddr)) {
            return remoteAddr;
        }

        String forwardedClient = resolveForwardedChain(request.getHeader("X-Forwarded-For"));
        if (forwardedClient != null) {
            return forwardedClient;
        }

        String realIp = request.getHeader("X-Real-IP");
        if (isValidIp(realIp) && !isTrustedProxy(realIp.trim())) {
            return realIp.trim();
        }
        return remoteAddr;
    }

    /**
     * Walks the X-Forwarded-For chain right-to-left and returns the first valid IP
     * appended by an untrusted hop — the client as seen by the outermost proxy we trust.
     */
    private String resolveForwardedChain(String forwardedFor) {
        if (!StringUtils.hasText(forwardedFor)) {
            return null;
        }
        String[] hops = forwardedFor.split(",");
        for (int i = hops.length - 1; i >= 0; i--) {
            String candidate = hops[i].trim();
            if (!isValidIp(candidate) || isTrustedProxy(candidate)) {
                continue;
            }
            return candidate;
        }
        return null;
    }

    private boolean isTrustedProxy(String ip) {
        return trustedProxyMatchers.stream().anyMatch(matcher -> matcher.matches(ip));
    }

    private boolean isValidIp(String ip) {
        return ip != null
                && !ip.isBlank()
                && ip.length() <= 45
                && SAFE_IP_PATTERN.matcher(ip.trim()).matches();
    }
}
