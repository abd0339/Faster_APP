package com.faster.backend.security;

import com.faster.backend.entity.Order;
import com.faster.backend.entity.User;
import com.faster.backend.exception.NotFoundException;
import com.faster.backend.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.regex.Pattern;

/**
 * STOMP channel interceptor — authenticates the session on connect and
 * authorizes every subscription by destination.
 *
 * SECURITY FIX (review 2026-11-01). The previous version only matched
 * StompCommand.CONNECT and never looked past authentication, which left
 * three real holes:
 *
 *  1. STOMP 1.1/1.2 allows a client's opening frame to be either CONNECT
 *     or its alias STOMP — matching only CONNECT let a client using the
 *     STOMP frame connect with no authentication at all.
 *  2. Nothing checked the token blacklist (logout) or re-checked the
 *     user's current isBlocked status, unlike JwtAuthFilter on the REST
 *     side — a blocked or logged-out user's still-valid JWT kept full
 *     WebSocket access for up to the token's remaining 10-day life.
 *  3. Authentication was the ONLY gate. Once connected with any valid
 *     JWT, a client could SUBSCRIBE to any destination — including
 *     another user's /topic/order/{id} or /topic/driver/{id}, or the
 *     admin-only /topic/admin/** channels.
 *
 * This version re-checks blacklist + isBlocked on every CONNECT/STOMP
 * frame (same rule as JwtAuthFilter), and authorizes every SUBSCRIBE
 * against the destination before it's allowed through.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class StompChannelInterceptor implements ChannelInterceptor {

    // Shared with JwtAuthFilter — see JwtAuthenticationSupport's own doc
    // for why this used to be two independently-drifting copies of the
    // same blacklist/validity/blocked checks.
    private final JwtAuthenticationSupport jwtAuthenticationSupport;
    private final LiveSessions liveSessions;
    private final AuthenticatedUserResolver authenticatedUserResolver;
    private final OrderRepository orderRepository;

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor
                .getAccessor(message, StompHeaderAccessor.class);

        if (accessor == null) {
            return message;
        }

        StompCommand command = accessor.getCommand();

        // Fix #1 — STOMP is CONNECT's protocol-level alias (used by many
        // client libraries for version negotiation); both must be
        // authenticated the same way, or STOMP-frame clients bypass auth
        // entirely.
        if (StompCommand.CONNECT.equals(command)
                || StompCommand.STOMP.equals(command)) {
            authenticateConnect(accessor);
        } else if (StompCommand.SUBSCRIBE.equals(command)) {
            authorizeSubscribe(accessor);
        } else if (StompCommand.SEND.equals(command)) {
            authorizeSend(accessor);
        }

        return message;
    }

    // Only the server may publish to /topic and /queue. The simple broker
    // relays a client SEND addressed to those prefixes straight to every
    // subscriber, so without this anyone could forge order or account
    // messages. Clients may only call @MessageMapping handlers (/app).
    private void authorizeSend(StompHeaderAccessor accessor) {
        recheck(accessor);
        String destination = accessor.getDestination();
        if (accessor.getUser() == null
                || destination == null
                || !destination.startsWith("/app/")) {
            throw new IllegalArgumentException(
                    "Not authorized to send to " + destination);
        }
    }

    private void authenticateConnect(StompHeaderAccessor accessor) {
        String bearer = accessor.getFirstNativeHeader("Authorization");
        if (bearer == null || !bearer.startsWith("Bearer ")) {
            throw new IllegalArgumentException("Missing Authorization header on CONNECT");
        }

        String token = bearer.substring(7);

        // Fix #2 — same checks JwtAuthFilter does on every REST request:
        // a revoked (logged-out) token, a deleted account, or a
        // since-blocked account must not get a live socket. Unlike
        // JwtAuthFilter, a WS CONNECT always requires authentication, so
        // a null (missing/invalid/expired token) result is itself an
        // error here.
        try {
            var auth = jwtAuthenticationSupport.authenticate(token);
            if (auth == null) {
                throw new IllegalArgumentException("Invalid or missing WS token");
            }
            accessor.setUser(auth);
            Map<String, Object> attributes = accessor.getSessionAttributes();
            if (attributes != null) {
                attributes.put(TOKEN, token);
                attributes.put(CHECKED_AT, System.currentTimeMillis());
            }
            liveSessions.bind(accessor.getSessionId(), auth.getName(), token);
        } catch (JwtAuthenticationSupport.AuthRejected e) {
            throw new IllegalArgumentException(e.getMessage());
        }
    }

    // Fix #3 — per-destination authorization. The Principal set at
    // CONNECT is carried on the STOMP session by Spring, so it's
    // available here without re-parsing the JWT; one DB lookup confirms
    // the caller's current id/role (subscriptions are low-frequency —
    // once per topic per connection — so this costs nothing meaningful).
    private void authorizeSubscribe(StompHeaderAccessor accessor) {
        recheck(accessor);
        String destination = accessor.getDestination();
        var principal = accessor.getUser();

        if (destination == null || principal == null) {
            throw new IllegalArgumentException("Unauthorized subscription");
        }

        // Shared with the 11 REST controllers that resolve the
        // authenticated principal the same way — see
        // AuthenticatedUserResolver's own doc. The Principal set at
        // CONNECT (see authenticateConnect above) is always the
        // Authentication token this interceptor itself created.
        User user;
        try {
            user = authenticatedUserResolver.resolve((Authentication) principal);
        } catch (NotFoundException | ClassCastException e) {
            throw new IllegalArgumentException("Unauthorized subscription");
        }

        boolean isAdmin = user.getRole() == User.Role.ADMIN;

        if (isAdmin) {
            if (!ADMIN_TOPICS.matcher(destination).matches()) {
                throw new IllegalArgumentException(
                        "Not authorized to subscribe to " + destination);
            }
            return;
        }

        if (destination.startsWith("/topic/admin/")) {
            throw new IllegalArgumentException(
                    "Not authorized to subscribe to " + destination);
        }

        // The exchange rate is broadcast to /topic/exchange-rate on
        // change; this allows subscribing to it. Not role-specific: the rate
        // is readable by any authenticated user via GET /api/exchange-rate
        // (see ExchangeRateController), so any authenticated user may
        // also subscribe to its live updates.
        if (destination.equals("/topic/exchange-rate")) {
            return;
        }

        if (destination.startsWith("/topic/driver/")) {
            requireOwnId(destination, "/topic/driver/", user, User.Role.DRIVER);
            return;
        }

        if (destination.startsWith("/topic/merchant/")) {
            requireOwnId(destination, "/topic/merchant/", user, User.Role.MERCHANT);
            return;
        }

        if (destination.startsWith("/topic/order/")) {
            authorizeOrderTopic(destination, user);
            return;
        }

        if (destination.startsWith("/topic/chat/")) {
            authorizeChat(destination, user);
            return;
        }

        if (destination.startsWith("/topic/driver-position/")) {
            authorizeDriverPosition(destination, user);
            return;
        }

        // Unrecognized destination — fail closed rather than silently
        // allowing a future topic to go unauthorized by default.
        throw new IllegalArgumentException(
                "Not authorized to subscribe to " + destination);
    }

    // Everything the dashboards need, but no chats: those only through
    // ChatService.readAsAdmin, after a reported problem. Whole names only,
    // because the broker would also accept patterns such as "/topic/**".
    private static final Pattern ADMIN_TOPICS = Pattern.compile(
            "/topic/(exchange-rate|admin/[a-z-]+|(order|driver|merchant|driver-position)/[0-9]+)");

    private void requireOwnId(String destination, String prefix,
                               User user, User.Role expectedRole) {
        Long topicId = parseTrailingId(destination, prefix);
        if (user.getRole() != expectedRole
                || topicId == null
                || !topicId.equals(user.getId())) {
            throw new IllegalArgumentException(
                    "Not authorized to subscribe to " + destination);
        }
    }

    private void authorizeOrderTopic(String destination, User user) {
        Long orderId = parseTrailingId(destination, "/topic/order/");
        if (orderId == null) {
            throw new IllegalArgumentException(
                    "Not authorized to subscribe to " + destination);
        }

        Order order = orderRepository.findById(orderId).orElse(null);
        if (order == null) {
            throw new IllegalArgumentException(
                    "Not authorized to subscribe to " + destination);
        }

        boolean isParty =
                order.isFor(user)
                || (order.getDriver() != null && order.getDriver().getId().equals(user.getId()))
                || (order.getMerchant() != null && order.getMerchant().getId().equals(user.getId()));

        if (!isParty) {
            throw new IllegalArgumentException(
                    "Not authorized to subscribe to " + destination);
        }
    }

    // "/topic/chat/{order}/{driver}": the driver who carries the order now and
    // its customer. A driver who left keeps a topic nobody writes to.
    private void authorizeChat(String destination, User user) {
        String[] ids = destination.substring("/topic/chat/".length()).split("/", -1);
        Long orderId = ids.length == 2 ? parseTrailingId(ids[0], "") : null;
        Long driverId = ids.length == 2 ? parseTrailingId(ids[1], "") : null;
        Order order = orderId == null || driverId == null ? null
                : orderRepository.findById(orderId).orElse(null);
        if (order == null || !order.carried() || order.getDriver() == null
                || !order.getDriver().getId().equals(driverId)
                || !driverId.equals(user.getId()) && !order.isFor(user)) {
            throw new IllegalArgumentException(
                    "Not authorized to subscribe to " + destination);
        }
    }

    // Where the driver of an order is: only for its customer, as in
    // OrderService.getDriverPosition.
    private void authorizeDriverPosition(String destination, User user) {
        Long orderId = parseTrailingId(destination, "/topic/driver-position/");
        Order order = orderId == null ? null
                : orderRepository.findById(orderId).orElse(null);
        if (order == null || !order.isFor(user)) {
            throw new IllegalArgumentException(
                    "Not authorized to subscribe to " + destination);
        }
    }

    private Long parseTrailingId(String destination, String prefix) {
        try {
            String idPart = destination.substring(prefix.length());
            // Guard against a sub-path slipping through, e.g.
            // "/topic/driver/5/extra" — only a bare numeric id is valid.
            if (idPart.isEmpty() || idPart.contains("/")) {
                return null;
            }
            return Long.parseLong(idPart);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static final String TOKEN = "faster.token";
    private static final String CHECKED_AT = "faster.checkedAt";
    private static final long RECHECK_MILLIS = 30_000;

    // A connection signs in once, but the password can change or the
    // account be closed while it stays open. The same checks as a new
    // sign-in are repeated at most every 30 s, on what the connection does
    // (subscribing, sending GPS); a connection that fails them is closed.
    private void recheck(StompHeaderAccessor accessor) {
        Map<String, Object> attributes = accessor.getSessionAttributes();
        if (attributes == null || !(attributes.get(TOKEN) instanceof String token)) {
            return;
        }
        long now = System.currentTimeMillis();
        if (attributes.get(CHECKED_AT) instanceof Long checked
                && now - checked < RECHECK_MILLIS) {
            return;
        }
        boolean valid;
        try {
            valid = jwtAuthenticationSupport.authenticate(token) != null;
        } catch (JwtAuthenticationSupport.AuthRejected e) {
            valid = false;
        }
        if (!valid) {
            liveSessions.close(accessor.getSessionId());
            throw new IllegalArgumentException("This session has ended. Please sign in again.");
        }
        attributes.put(CHECKED_AT, now);
    }
}
