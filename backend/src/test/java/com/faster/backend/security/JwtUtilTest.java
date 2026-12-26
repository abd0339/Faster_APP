package com.faster.backend.security;

import io.jsonwebtoken.CompressionCodecs;
import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JwtUtilTest {

    private static final String SECRET = "only-for-tests-only-for-tests-only-for-tests";

    private final JwtUtil jwtUtil = new JwtUtil();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(jwtUtil, "jwtSecret", SECRET);
        ReflectionTestUtils.setField(jwtUtil, "jwtExpirationMs", 60_000L);
        jwtUtil.init();
    }

    @Test
    void ourOwnTokensAreAccepted() {
        String token = jwtUtil.generateToken("rana@example.test", "CUSTOMER");
        assertTrue(jwtUtil.validateToken(token));
        assertEquals("rana@example.test", jwtUtil.getEmailFromToken(token));
    }

    // We never make them, and unpacking one costs memory before its signature
    // is even checked.
    @Test
    void aCompressedTokenIsRefused() {
        JwtBuilder token = Jwts.builder().setSubject("rana@example.test")
                .signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8)));
        assertTrue(jwtUtil.validateToken(token.compact()));
        assertFalse(jwtUtil.validateToken(token.compressWith(CompressionCodecs.DEFLATE).compact()));
    }
}
