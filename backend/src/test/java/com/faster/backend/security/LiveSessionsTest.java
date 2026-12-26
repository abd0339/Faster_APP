package com.faster.backend.security;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;

class LiveSessionsTest {

    private final LiveSessions sessions = new LiveSessions();
    private final WebSocketHandler handler = sessions.decorate(mock(WebSocketHandler.class));

    private WebSocketSession open(String id, String email) throws Exception {
        WebSocketSession socket = mock(WebSocketSession.class);
        when(socket.getId()).thenReturn(id);
        handler.afterConnectionEstablished(socket);
        sessions.bind(id, email, "token-" + id);
        return socket;
    }

    @Test
    void onlyThatUsersConnectionsAreClosed() throws Exception {
        WebSocketSession phone = open("a", "Rana@Example.test");
        WebSocketSession laptop = open("b", "rana@example.test");
        WebSocketSession other = open("c", "sami@example.test");

        sessions.closeAll("rana@example.test");

        verify(phone).close(any(CloseStatus.class));
        verify(laptop).close(any(CloseStatus.class));
        verify(other, never()).close(any(CloseStatus.class));
    }

    @Test
    void aClosedConnectionIsForgotten() throws Exception {
        WebSocketSession phone = open("a", "rana@example.test");
        handler.afterConnectionClosed(phone, CloseStatus.NORMAL);

        sessions.closeAll("rana@example.test");

        verify(phone, never()).close(any(CloseStatus.class));
    }

    @Test
    void signingOutOnOnePhoneLeavesTheOtherConnected() throws Exception {
        WebSocketSession phone = open("a", "rana@example.test");
        WebSocketSession laptop = open("b", "rana@example.test");

        sessions.closeToken("token-a");

        verify(phone).close(any(CloseStatus.class));
        verify(laptop, never()).close(any(CloseStatus.class));
    }
}
