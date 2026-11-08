package com.natsu.lightbox.security;

import com.natsu.lightbox.entity.DemoSessionEntity;
import com.natsu.lightbox.mapper.DemoSessionMapper;
import com.natsu.lightbox.service.demo.DemoSessionRequestScope;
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
    private final DemoSessionMapper demoSessionMapper;
    private final UserTokenRevocationRegistry tokenRevocationRegistry;

    public JwtAuthenticationFilter(
            JwtTokenProvider jwtTokenProvider,
            LightBoxUserDetailsService userDetailsService,
            DemoSessionMapper demoSessionMapper,
            UserTokenRevocationRegistry tokenRevocationRegistry) {
        this.jwtTokenProvider = jwtTokenProvider;
        this.userDetailsService = userDetailsService;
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
            // The uid claim is signed, so both revocation checks (jti blacklist and
            // the credential-change boundary) can run in one query before the user
            // row is loaded. Tokens minted before the claim existed fall back to the
            // loaded user's id below.
            Long tokenUserId = tokenContext.userId();
            if (tokenRevocationRegistry.isRevoked(tokenContext.tokenId(), tokenUserId, tokenContext.issuedAt())) {
                filterChain.doFilter(request, response);
                return;
            }
            LoginUser baseUser = (LoginUser) userDetailsService.loadUserByUsername(tokenContext.username());
            LoginUser userDetails = baseUser.withTokenContext(
                    tokenContext.tokenType(), tokenContext.actorUserId(), tokenContext.demoSessionId());
            if (!userDetails.isEnabled()
                    || !userDetails.isAccountNonExpired()
                    || (tokenUserId == null
                            && tokenRevocationRegistry.isRevoked(
                                    tokenContext.tokenId(), baseUser.getUserId(), tokenContext.issuedAt()))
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
            DemoSessionEntity session = DemoSessionRequestScope.find();
            if (session == null) {
                session = demoSessionMapper.selectById(tokenContext.demoSessionId());
                DemoSessionRequestScope.remember(session);
            }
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
