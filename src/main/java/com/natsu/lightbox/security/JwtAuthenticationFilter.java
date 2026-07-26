package com.natsu.lightbox.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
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

    public JwtAuthenticationFilter(JwtTokenProvider jwtTokenProvider,
                                   LightBoxUserDetailsService userDetailsService,
                                   TokenBlacklist tokenBlacklist) {
        this.jwtTokenProvider = jwtTokenProvider;
        this.userDetailsService = userDetailsService;
        this.tokenBlacklist = tokenBlacklist;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
        throws ServletException, IOException {
        String token = resolveToken(request);
        if (StringUtils.hasText(token) && jwtTokenProvider.validateToken(token)
            && SecurityContextHolder.getContext().getAuthentication() == null) {
            JwtTokenProvider.TokenContext tokenContext = jwtTokenProvider.getTokenContext(token);
            if (tokenBlacklist.isRevoked(tokenContext.tokenId())) {
                filterChain.doFilter(request, response);
                return;
            }
            LoginUser baseUser = (LoginUser) userDetailsService.loadUserByUsername(tokenContext.username());
            LoginUser userDetails = baseUser.withTokenContext(
                tokenContext.tokenType(), tokenContext.actorUserId(), tokenContext.demoSessionId());
            if (!userDetails.isEnabled() || !userDetails.isAccountNonExpired()) {
                filterChain.doFilter(request, response);
                return;
            }
            UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
                userDetails, null, userDetails.getAuthorities());
            authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
            SecurityContextHolder.getContext().setAuthentication(authentication);
        }
        filterChain.doFilter(request, response);
    }

    private String resolveToken(HttpServletRequest request) {
        return BearerTokens.strip(request.getHeader(HttpHeaders.AUTHORIZATION));
    }
}

