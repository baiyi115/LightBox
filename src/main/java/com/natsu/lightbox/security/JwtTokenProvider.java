package com.natsu.lightbox.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.time.Instant;
import java.time.Duration;
import java.util.Date;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

@Component
public class JwtTokenProvider {

    private final JwtProperties jwtProperties;

    public JwtTokenProvider(JwtProperties jwtProperties) {
        this.jwtProperties = jwtProperties;
    }

    public String generateToken(LoginUser loginUser) {
        return generateToken(loginUser, AuthTokenType.USER, jwtProperties.getAccessTokenTtl(),
            loginUser.getUserId(), null);
    }

    public String generateToken(LoginUser loginUser,
                                AuthTokenType tokenType,
                                Duration ttl,
                                Long actorUserId,
                                String demoSessionId) {
        Instant now = Instant.now();
        Instant expiry = now.plus(ttl == null ? jwtProperties.getAccessTokenTtl() : ttl);
        var builder = Jwts.builder()
            .id(UUID.randomUUID().toString())
            .subject(loginUser.getUsername())
            .claim("uid", loginUser.getUserId())
            .claim("token_type", (tokenType == null ? AuthTokenType.USER : tokenType).name())
            .claim("actor_uid", actorUserId == null ? loginUser.getUserId() : actorUserId)
            .issuedAt(Date.from(now))
            .expiration(Date.from(expiry));
        if (StringUtils.hasText(demoSessionId)) {
            builder.claim("demo_session_id", demoSessionId);
        }
        return builder.signWith(getSigningKey()).compact();
    }

    public String getUsernameFromToken(String token) {
        return parseClaims(token).getSubject();
    }

    public TokenContext getTokenContext(String token) {
        Claims claims = parseClaims(token);
        Number actorId = claims.get("actor_uid", Number.class);
        Date expiration = claims.getExpiration();
        Date issuedAt = claims.getIssuedAt();
        return new TokenContext(
            claims.getId(),
            claims.getSubject(),
            AuthTokenType.from(claims.get("token_type", String.class)),
            actorId == null ? null : actorId.longValue(),
            claims.get("demo_session_id", String.class),
            issuedAt == null ? null : issuedAt.toInstant(),
            expiration == null ? null : expiration.toInstant());
    }

    public boolean validateToken(String token) {
        if (!StringUtils.hasText(token)) {
            return false;
        }
        try {
            parseClaims(token);
            return true;
        } catch (Exception ex) {
            return false;
        }
    }

    private Claims parseClaims(String token) {
        return Jwts.parser()
            .verifyWith(getSigningKey())
            .build()
            .parseSignedClaims(token)
            .getPayload();
    }

    private SecretKey getSigningKey() {
        return Keys.hmacShaKeyFor(jwtProperties.resolvedSecretBytes());
    }

    public record TokenContext(
        String tokenId,
        String username,
        AuthTokenType tokenType,
        Long actorUserId,
        String demoSessionId,
        Instant issuedAt,
        Instant expiresAt
    ) {}
}
