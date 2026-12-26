package com.faster.backend.security;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The open live (WebSocket) connections and whose they are, so they can be
 * ended on sign-out, when a password is changed, or when an account is blocked
 * or closed. Without this a connection opened before kept receiving that
 * user's order updates.
 */
@Slf4j
@Component
public class LiveSessions {

    private final Map<String, WebSocketSession> sockets = new ConcurrentHashMap<>();
    private final Map<String, String> owners = new ConcurrentHashMap<>();
    private final Map<String, String> tokens = new ConcurrentHashMap<>();

    /** Wraps the WebSocket handler to see connections open and close. */
    public WebSocketHandler decorate(WebSocketHandler handler) {
        return new WebSocketHandlerDecorator(handler) {
            @Override
            public void afterConnectionEstablished(WebSocketSession session) throws Exception {
                sockets.put(session.getId(), session);
                super.afterConnectionEstablished(session);
            }

            @Override
            public void afterConnectionClosed(WebSocketSession session, CloseStatus status)
                    throws Exception {
                sockets.remove(session.getId());
                owners.remove(session.getId());
                tokens.remove(session.getId());
                super.afterConnectionClosed(session, status);
            }
        };
    }

    /** Called once the connection has signed in. */
    public void bind(String sessionId, String email, String token) {
        if (sessionId != null && email != null) {
            owners.put(sessionId, email.toLowerCase());
            tokens.put(sessionId, token);
        }
    }

    public void closeAll(String email) {
        if (email == null) {
            return;
        }
        closeWhere(owners, email.toLowerCase());
    }

    /** Only the connections of this sign-in: other phones stay connected. */
    public void closeToken(String token) {
        closeWhere(tokens, token);
    }

    private void closeWhere(Map<String, String> values, String wanted) {
        values.forEach((sessionId, value) -> {
            if (value.equals(wanted)) {
                close(sessionId);
            }
        });
    }

    public void close(String sessionId) {
        WebSocketSession socket = sessionId == null ? null : sockets.get(sessionId);
        if (socket == null) {
            return;
        }
        try {
            socket.close(CloseStatus.POLICY_VIOLATION.withReason("Signed out"));
        } catch (IOException e) {
            log.warn("Could not close live connection {}: {}", sessionId, e.getMessage());
        }
    }

    int count() {
        return sockets.size();
    }
}
