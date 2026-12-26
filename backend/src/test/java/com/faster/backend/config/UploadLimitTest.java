package com.faster.backend.config;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import com.faster.backend.exception.BusinessException;
import com.faster.backend.security.AuthenticatedUserResolver;
import com.faster.backend.service.RedisDailyCounterService;

/** One account could fill the disk of the server. */
class UploadLimitTest {

    private final RedisDailyCounterService counter = mock(RedisDailyCounterService.class);
    private final AuthenticatedUserResolver resolver = mock(AuthenticatedUserResolver.class);
    private final UploadLimit limit = new UploadLimit(counter, resolver, 200);

    @BeforeEach
    void setUp() {
        lenient().when(resolver.resolveIdOrNull(any())).thenReturn(5L);
    }

    private boolean send(String contentType) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/merchant/items/1/image");
        request.setContentType(contentType);
        return limit.preHandle(request, new MockHttpServletResponse(), this);
    }

    @Test
    void theLastAllowedUploadPassesAndTheNextDoesNot() {
        when(counter.incrementWithDailyWindow("uploads:userday:5")).thenReturn(200L, 201L);
        assertTrue(send("multipart/form-data; boundary=x"));
        assertThrows(BusinessException.class, () -> send("multipart/form-data; boundary=x"));
    }

    @Test
    void otherRequestsAreNotCounted() {
        assertTrue(send("application/json"));
        assertTrue(send(null));
        verify(counter, never()).incrementWithDailyWindow(anyString());
    }

    @Test
    void uploadsWorkWithoutRedis() {
        when(counter.incrementWithDailyWindow(anyString())).thenThrow(new IllegalStateException("down"));
        assertTrue(send("multipart/form-data; boundary=x"));
    }
}
