package com.faster.backend.security;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.faster.backend.entity.User;
import com.faster.backend.repository.UserRepository;
import com.faster.backend.service.TokenBlacklistService;

class JwtAuthenticationSupportTest {

    private final JwtUtil jwtUtil = new JwtUtil();
    private final User user = User.builder().id(1L).email("a@b.test").build();
    private JwtAuthenticationSupport support;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(jwtUtil, "jwtSecret", "0123456789012345678901234567890123456789");
        ReflectionTestUtils.setField(jwtUtil, "jwtExpirationMs", 60_000L);
        jwtUtil.init();
        UserRepository users = mock(UserRepository.class);
        when(users.findByEmail(any())).thenReturn(Optional.of(user));
        support = new JwtAuthenticationSupport(jwtUtil, mock(TokenBlacklistService.class), users);
    }

    @Test
    void sessionsFromBeforeAPasswordChangeAreRejected() {
        String token = jwtUtil.generateToken("a@b.test", "CUSTOMER");
        assertNotNull(support.authenticate(token));

        user.setPasswordChangedAt(LocalDateTime.now().plusSeconds(2));
        assertThrows(JwtAuthenticationSupport.AuthRejected.class,
                () -> support.authenticate(token));
    }

    @Test
    void signingInInTheSameSecondAsTheChangeWorks() {
        user.setPasswordChangedAt(LocalDateTime.now());
        assertNotNull(support.authenticate(jwtUtil.generateToken("a@b.test", "CUSTOMER")));
    }

    @Test
    void aClosedAccountIsSignedOut() {
        String token = jwtUtil.generateToken("a@b.test", "CUSTOMER");
        user.setIsActive(false);
        assertThrows(JwtAuthenticationSupport.AuthRejected.class,
                () -> support.authenticate(token));
    }
}
