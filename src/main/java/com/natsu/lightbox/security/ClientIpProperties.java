package com.natsu.lightbox.security;

import java.util.List;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "lightbox.security.client-ip")
public class ClientIpProperties {

    /**
     * Proxy IPs/CIDRs whose X-Forwarded-For / X-Real-IP headers may be trusted.
     * Requests arriving from any other source are attributed to their remote address,
     * so clients cannot spoof the headers to bypass rate limiting or brute-force locks.
     */
    private List<String> trustedProxies = List.of("127.0.0.1", "::1");
}
