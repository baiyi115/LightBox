package com.natsu.lightbox.security;

import com.natsu.lightbox.entity.DemoSessionEntity;
import com.natsu.lightbox.mapper.DemoSessionMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.LocalDateTime;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtTokenProvider jwtTokenProvider;
    private final LightBoxUserDetailsService userDetailsService;
    private final TokenBlacklist tokenBlacklist;
    private final DemoSessionMapper demoSessionMapper;
    private final UserTokenRevocationRegistry tokenRevocationRegistry;

    public JwtAuthenticationFilter(
            JwtTokenProvider jwtTokenProvider,
            LightBoxUserDetailsService userDetailsService,
            TokenBlacklist tokenBlacklist,
            DemoSessionMapper demoSessionMapper,
            UserTokenRevocationRegistry tokenRevocationRegistry) {
        this.jwtTokenProvider = jwtTokenProvider;
        this.userDetailsService = userDetailsService;
        this.tokenBlacklist = tokenBlacklist;
        this.demoSessionMapper = demoSessionMapper;
        this.tokenRevocationRegistry = tokenRevocationRegistry;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String token = resolveToken(request);
        if (StringUtils.hasText(token) && SecurityContextHolder.getContext().getAuthentication() == null) {
            JwtTokenProvider.TokenContext tokenContext = jwtTokenProvider.getTokenContextIfValid(token);
            if (tokenContext == null) {
                filterChain.doFilter(request, response);
                return;
            }
            if (tokenBlacklist.isRevoked(tokenContext.tokenId())) {
                filterChain.doFilter(request, response);
                return;
            }
            LoginUser baseUser = (LoginUser) userDetailsService.loadUserByUsername(tokenContext.username());
            LoginUser userDetails = baseUser.withTokenContext(
                    tokenContext.tokenType(), tokenContext.actorUserId(), tokenContext.demoSessionId());
            if (!userDetails.isEnabled()
                    || !userDetails.isAccountNonExpired()
                    || tokenRevocationRegistry.isRevoked(baseUser.getUserId(), tokenContext.issuedAt())
                    || isRevokedDemoSession(tokenContext)) {
                filterChain.doFilter(request, response);
                return;
            }
            UsernamePasswordAuthenticationToken authentication =
                    new UsernamePasswordAuthenticationToken(userDetails, null, userDetails.getAuthorities());
            authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
            SecurityContextHolder.getContext().setAuthentication(authentication);
        }
        filterChain.doFilter(request, response);
    }

    /**
     * Demo users stay enabled until their scheduled cleanup, so a revoked or closed
     * session must be checked here — otherwise the DEMO token would keep passing
     * authentication on endpoints outside the demo capability guards.
     */
    private boolean isRevokedDemoSession(JwtTokenProvider.TokenContext tokenContext) {
        if (tokenContext.tokenType() != AuthTokenType.DEMO || !StringUtils.hasText(tokenContext.demoSessionId())) {
            return false;
        }
        try {
            DemoSessionEntity session = demoSessionMapper.selectById(tokenContext.demoSessionId());
            return session == null
                    || !"ACTIVE".equals(session.getStatus())
                    || session.getExpiresAt() == null
                    || !session.getExpiresAt().isAfter(LocalDateTime.now());
        } catch (Exception ex) {
            // Fail closed would kill all demo traffic on a transient DB error;
            // the capability guards still protect write paths.
            return false;
        }
    }

    private String resolveToken(HttpServletRequest request) {
        return BearerTokens.strip(request.getHeader(HttpHeaders.AUTHORIZATION));
    }
}
