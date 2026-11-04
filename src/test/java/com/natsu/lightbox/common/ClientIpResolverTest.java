package com.natsu.lightbox.common;

import static org.assertj.core.api.Assertions.assertThat;

import com.natsu.lightbox.security.ClientIpProperties;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class ClientIpResolverTest {

    @Test
    void productionMustKeepSocketAddressBeforeTrustedProxyResolution() {
        var yaml = new org.springframework.beans.factory.config.YamlPropertiesFactoryBean();
        yaml.setResources(new org.springframework.core.io.ClassPathResource("application-prod.yaml"));
        var properties = yaml.getObject();
        assertThat(properties.getProperty("server.forward-headers-strategy")).isEqualTo("none");
        var request = new MockHttpServletRequest();
        request.setRemoteAddr("203.0.113.7");
        request.addHeader("Forwarded", "for=198.51.100.88");
        request.addHeader("X-Forwarded-For", "198.51.100.88");
        assertThat(new ClientIpResolver(new ClientIpProperties()).resolve(request))
                .isEqualTo("203.0.113.7");
    }

    @Test
    void shouldReturnRemoteAddrWhenNotFromTrustedProxy() {
        ClientIpResolver resolver = new ClientIpResolver(new ClientIpProperties());
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("198.51.100.7");
        request.addHeader("X-Forwarded-For", "1.2.3.4");
        request.addHeader("X-Real-IP", "5.6.7.8");

        assertThat(resolver.resolve(request)).isEqualTo("198.51.100.7");
    }

    @Test
    void shouldResolveSingleForwardedHopFromTrustedProxy() {
        ClientIpResolver resolver = new ClientIpResolver(new ClientIpProperties());
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("127.0.0.1");
        request.addHeader("X-Forwarded-For", "203.0.113.8");

        assertThat(resolver.resolve(request)).isEqualTo("203.0.113.8");
    }

    @Test
    void shouldResolveRightmostUntrustedHopFromMultiLevelProxyChain() {
        ClientIpResolver resolver = new ClientIpResolver(new ClientIpProperties());
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("127.0.0.1");
        request.addHeader("X-Forwarded-For", "203.0.113.8, 10.0.0.9");

        assertThat(resolver.resolve(request)).isEqualTo("10.0.0.9");
    }

    @Test
    void shouldSkipInvalidHopsWhenResolvingForwardedChain() {
        ClientIpResolver resolver = new ClientIpResolver(new ClientIpProperties());
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("127.0.0.1");
        request.addHeader("X-Forwarded-For", "injected\r\nevil, , 203.0.113.8");

        assertThat(resolver.resolve(request)).isEqualTo("203.0.113.8");
    }

    @Test
    void shouldFallBackToRemoteAddrWhenForwardedChainIsEntirelyTrusted() {
        ClientIpResolver resolver = new ClientIpResolver(new ClientIpProperties());
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("127.0.0.1");
        request.addHeader("X-Forwarded-For", "127.0.0.1, ::1");

        assertThat(resolver.resolve(request)).isEqualTo("127.0.0.1");
    }

    @Test
    void shouldUseRealIpHeaderWhenForwardedForIsAbsent() {
        ClientIpResolver resolver = new ClientIpResolver(new ClientIpProperties());
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("127.0.0.1");
        request.addHeader("X-Real-IP", "203.0.113.8");

        assertThat(resolver.resolve(request)).isEqualTo("203.0.113.8");
    }

    @Test
    void shouldSupportCidrTrustedProxies() {
        ClientIpProperties properties = new ClientIpProperties();
        properties.setTrustedProxies(List.of("10.0.0.0/8"));
        ClientIpResolver resolver = new ClientIpResolver(properties);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("10.1.2.3");
        request.addHeader("X-Forwarded-For", "203.0.113.8");

        assertThat(resolver.resolve(request)).isEqualTo("203.0.113.8");
    }

    @Test
    void shouldSupportIpv6TrustedProxy() {
        ClientIpResolver resolver = new ClientIpResolver(new ClientIpProperties());
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("::1");
        request.addHeader("X-Forwarded-For", "2001:db8::1");

        assertThat(resolver.resolve(request)).isEqualTo("2001:db8::1");
    }

    @Test
    void shouldReturnUnknownWhenRemoteAddrIsMissing() {
        ClientIpResolver resolver = new ClientIpResolver(new ClientIpProperties());
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("");

        assertThat(resolver.resolve(request)).isEqualTo("unknown");
    }
}
