package com.natsu.lightbox.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

@Component
public class JwtTokenProvider {

    private final JwtProperties jwtProperties;
    private final SecretKey signingKey;

    public JwtTokenProvider(JwtProperties jwtProperties) {
        this.jwtProperties = jwtProperties;
        this.signingKey = Keys.hmacShaKeyFor(jwtProperties.resolvedSecretBytes());
    }

    public String generateToken(LoginUser loginUser) {
        return generateToken(
                loginUser, AuthTokenType.USER, jwtProperties.getAccessTokenTtl(), loginUser.getUserId(), null);
    }

    public String generateToken(
            LoginUser loginUser, AuthTokenType tokenType, Duration ttl, Long actorUserId, String demoSessionId) {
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
        return builder.signWith(signingKey).compact();
    }

    public String getUsernameFromToken(String token) {
        return parseClaims(token).getSubject();
    }

    public TokenContext getTokenContext(String token) {
        Claims claims = parseClaims(token);
        Number userId = claims.get("uid", Number.class);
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
                expiration == null ? null : expiration.toInstant(),
                userId == null ? null : userId.longValue());
    }

    public TokenContext getTokenContextIfValid(String token) {
        if (!StringUtils.hasText(token)) {
            return null;
        }
        try {
            return getTokenContext(token);
        } catch (Exception ex) {
            return null;
        }
    }

    public boolean validateToken(String token) {
        return getTokenContextIfValid(token) != null;
    }

    private Claims parseClaims(String token) {
        return Jwts.parser()
                .verifyWith(signingKey)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    public record TokenContext(
            String tokenId,
            String username,
            AuthTokenType tokenType,
            Long actorUserId,
            String demoSessionId,
            Instant issuedAt,
            Instant expiresAt,
            /** The signed subject user's id, so revocation can be checked before the user row is loaded. */
            Long userId) {}
}
