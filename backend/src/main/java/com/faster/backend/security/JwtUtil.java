package com.faster.backend.security;

import io.jsonwebtoken.*;
import io.jsonwebtoken.security.Keys;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.time.Instant;
import java.util.Date;

/**
 * JWT helper.
 *
 * FIXES:
 *  - (HIGH) Fail fast at startup if the secret is missing or shorter than
 *    32 bytes. HS256 requires a >=256-bit key; a short secret either throws
 *    at runtime on the first token or (worse) is weak enough to brute force.
 *  - Secret bytes are read as explicit UTF-8 (previously platform-default).
 */
@Component
public class JwtUtil {

    @Value("${app.jwt.secret}")
    private String jwtSecret;

    @Value("${app.jwt.expiration-ms}")
    private long jwtExpirationMs;

    private Key signingKey;

    @PostConstruct
    void init() {
        if (jwtSecret == null || jwtSecret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException(
                    "JWT secret is missing or too short. Provide a JWT_SECRET " +
                    "of at least 32 characters (256 bits) via environment variable.");
        }
        this.signingKey = Keys.hmacShaKeyFor(jwtSecret.getBytes(StandardCharsets.UTF_8));
    }

    public String generateToken(String email, String role) {
        return Jwts.builder()
                .setSubject(email)
                .claim("role", role)
                .setIssuedAt(new Date())
                .setExpiration(new Date(System.currentTimeMillis() + jwtExpirationMs))
                .signWith(signingKey, SignatureAlgorithm.HS256)
                .compact();
    }

    public String getEmailFromToken(String token) {
        return parseClaims(token).getSubject();
    }

    public Instant getIssuedAtFromToken(String token) {
        return parseClaims(token).getIssuedAt().toInstant();
    }

    public String getRoleFromToken(String token) {
        return parseClaims(token).get("role", String.class);
    }

    /**
     * Milliseconds until this token expires naturally, or 0 if it
     * has already expired / can't be read.
     *
     * Used by the logout blacklist: a revoked token only needs to be
     * remembered until its own expiry, after which it's rejected by
     * signature validation anyway. That keeps the blacklist small and
     * self-cleaning instead of growing forever.
     */
    public long getRemainingValidityMillis(String token) {
        try {
            java.util.Date expiry = parseClaims(token).getExpiration();
            long remaining = expiry.getTime() - System.currentTimeMillis();
            return remaining > 0 ? remaining : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    public boolean validateToken(String token) {
        try {
            parseClaims(token);
            return true;
        } catch (JwtException | IllegalArgumentException e) {
            return false;
        }
    }

    private Claims parseClaims(String token) {
        return Jwts.parserBuilder()
                .setSigningKey(signingKey)
                // Asked before the content is unpacked, which happens before
                // the signature is checked. Our own tokens are never packed.
                .setCompressionCodecResolver(header -> {
                    if (header.getCompressionAlgorithm() != null) {
                        throw new UnsupportedJwtException("Compressed tokens are not accepted");
                    }
                    return null;
                })
                .build()
                .parseClaimsJws(token)   // throws on bad signature / expiry
                .getBody();
    }
}