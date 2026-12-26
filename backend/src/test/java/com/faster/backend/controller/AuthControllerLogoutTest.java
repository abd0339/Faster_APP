package com.faster.backend.controller;

import com.faster.backend.security.LiveSessions;
import com.faster.backend.service.AuthService;
import com.faster.backend.service.TokenBlacklistService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class AuthControllerLogoutTest {

    private final TokenBlacklistService blacklist = mock(TokenBlacklistService.class);
    private final LiveSessions liveSessions = mock(LiveSessions.class);
    private final AuthController controller =
            new AuthController(mock(AuthService.class), blacklist, liveSessions);

    @Test
    void signingOutAlsoEndsTheLiveConnection() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer abc");

        assertEquals(200, controller.logout(request).getStatusCode().value());

        verify(blacklist).blacklist("abc");
        verify(liveSessions).closeToken("abc");
    }

    @Test
    void signingOutWithoutATokenStillWorks() {
        assertEquals(200, controller.logout(new MockHttpServletRequest()).getStatusCode().value());
        verifyNoInteractions(blacklist, liveSessions);
    }
}
