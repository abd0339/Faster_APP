package com.faster.backend.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.DispatcherServlet;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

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

    @Test
    void aRefusedUploadIsLoggedWithItsReason() {
        Logger logger = (Logger) LoggerFactory.getLogger(UploadLimit.class);
        ListAppender<ILoggingEvent> lines = new ListAppender<>();
        lines.start();
        logger.addAppender(lines);
        try {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/merchant/items/1/image");
            request.setContentType("multipart/form-data; boundary=x");
            MockHttpServletResponse response = new MockHttpServletResponse();
            limit.afterCompletion(request, response, this, null);
            assertTrue(lines.list.isEmpty(), "a good upload is not logged");

            request.setAttribute(DispatcherServlet.EXCEPTION_ATTRIBUTE, new IllegalArgumentException("not a picture"));
            response.setStatus(400);
            limit.afterCompletion(request, response, this, null);
            assertEquals("Upload refused: user 5, /api/merchant/items/1/image, not a picture",
                    lines.list.get(0).getFormattedMessage());
        } finally {
            logger.detachAppender(lines);
        }
    }
}
