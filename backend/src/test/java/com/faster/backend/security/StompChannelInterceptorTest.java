package com.faster.backend.security;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import com.faster.backend.entity.Order;
import com.faster.backend.entity.User;
import com.faster.backend.repository.OrderRepository;
import com.faster.backend.repository.UserRepository;

/**
 * Covers the final whole-branch-review fix wave, finding #2:
 * StompChannelInterceptor's fail-closed SUBSCRIBE default rejected
 * /topic/exchange-rate because no allow-rule for it was ever added when
 * Task 1 wired up that broadcast. No test file for this class existed
 * at all before this one.
 *
 * Scope, per the dispatch: prove the new rule works (any authenticated
 * user can subscribe to /topic/exchange-rate), AND confirm every
 * pre-existing authorization rule still behaves exactly as before —
 * not just the new rule in isolation.
 *
 * These tests exercise {@link StompChannelInterceptor#preSend} directly
 * with hand-built SUBSCRIBE frames, each with its Principal set on the
 * accessor already (simulating what Spring's STOMP session carries
 * forward from an earlier CONNECT frame) — authenticateConnect's own
 * JWT/blacklist logic is Task-irrelevant here and is not re-tested.
 */
@ExtendWith(MockitoExtension.class)
class StompChannelInterceptorTest {

    private final LiveSessions liveSessions = org.mockito.Mockito.mock(LiveSessions.class);

    @Mock
    private JwtAuthenticationSupport jwtAuthenticationSupport;

    @Mock
    private UserRepository userRepository;

    @Mock
    private OrderRepository orderRepository;

    private StompChannelInterceptor interceptor;

    private static final String CUSTOMER_EMAIL = "customer@test.com";
    private static final String DRIVER_EMAIL = "driver@test.com";
    private static final String MERCHANT_EMAIL = "merchant@test.com";
    private static final String ADMIN_EMAIL = "admin@test.com";

    @BeforeEach
    void setUp() {
        // These tests exercise authorizeSubscribe only (see class doc) —
        // jwtAuthenticationSupport is unused here and stays an
        // unstubbed mock. AuthenticatedUserResolver is real, backed by
        // the same mocked userRepository stubUser() below already sets
        // up, since authorizeSubscribe now resolves through it instead
        // of calling userRepository directly.
        interceptor = new StompChannelInterceptor(
                jwtAuthenticationSupport, liveSessions,
                new AuthenticatedUserResolver(userRepository),
                orderRepository);
    }

    private Authentication principal(String email) {
        return new UsernamePasswordAuthenticationToken(
                email, null, List.of(new SimpleGrantedAuthority("ROLE_USER")));
    }

    private Message<byte[]> subscribeMessage(String destination, Authentication principal) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        accessor.setDestination(destination);
        accessor.setLeaveMutable(true);
        if (principal != null) {
            accessor.setUser(principal);
        }
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private void preSend(String destination, Authentication principal) {
        interceptor.preSend(
                subscribeMessage(destination, principal),
                mock(MessageChannel.class));
    }

    private void stubUser(String email, User.Role role, Long id) {
        lenient().when(userRepository.findByEmail(email))
                .thenReturn(Optional.of(User.builder()
                        .id(id)
                        .email(email)
                        .role(role)
                        .build()));
    }

    // ───────────────────────── NEW RULE: /topic/exchange-rate ─────────────────────────

    @Test
    void customerCanSubscribeToExchangeRateTopic() {
        stubUser(CUSTOMER_EMAIL, User.Role.CUSTOMER, 1L);

        assertDoesNotThrow(() ->
                preSend("/topic/exchange-rate", principal(CUSTOMER_EMAIL)));
    }

    @Test
    void driverCanSubscribeToExchangeRateTopic() {
        stubUser(DRIVER_EMAIL, User.Role.DRIVER, 2L);

        assertDoesNotThrow(() ->
                preSend("/topic/exchange-rate", principal(DRIVER_EMAIL)));
    }

    @Test
    void merchantCanSubscribeToExchangeRateTopic() {
        stubUser(MERCHANT_EMAIL, User.Role.MERCHANT, 3L);

        assertDoesNotThrow(() ->
                preSend("/topic/exchange-rate", principal(MERCHANT_EMAIL)));
    }

    @Test
    void adminCanSubscribeToExchangeRateTopic() {
        stubUser(ADMIN_EMAIL, User.Role.ADMIN, 4L);

        assertDoesNotThrow(() ->
                preSend("/topic/exchange-rate", principal(ADMIN_EMAIL)));
    }

    @Test
    void unauthenticatedCannotSubscribeToExchangeRateTopic() {
        assertThrows(IllegalArgumentException.class, () ->
                preSend("/topic/exchange-rate", null));
    }

    // ───────────────────────── REGRESSION: pre-existing rules unchanged ─────────────────────────

    @Test
    void adminCanSubscribeToAdminTopic() {
        stubUser(ADMIN_EMAIL, User.Role.ADMIN, 4L);

        assertDoesNotThrow(() ->
                preSend("/topic/admin/orders", principal(ADMIN_EMAIL)));
    }

    @Test
    void nonAdminCannotSubscribeToAdminTopic() {
        stubUser(CUSTOMER_EMAIL, User.Role.CUSTOMER, 1L);

        assertThrows(IllegalArgumentException.class, () ->
                preSend("/topic/admin/orders", principal(CUSTOMER_EMAIL)));
    }

    @Test
    void driverCanSubscribeToOwnDriverTopic() {
        stubUser(DRIVER_EMAIL, User.Role.DRIVER, 2L);

        assertDoesNotThrow(() ->
                preSend("/topic/driver/2", principal(DRIVER_EMAIL)));
    }

    @Test
    void driverCannotSubscribeToAnotherDriversTopic() {
        stubUser(DRIVER_EMAIL, User.Role.DRIVER, 2L);

        assertThrows(IllegalArgumentException.class, () ->
                preSend("/topic/driver/99", principal(DRIVER_EMAIL)));
    }

    @Test
    void nonDriverCannotSubscribeToDriverTopicEvenWithMatchingId() {
        stubUser(CUSTOMER_EMAIL, User.Role.CUSTOMER, 2L);

        assertThrows(IllegalArgumentException.class, () ->
                preSend("/topic/driver/2", principal(CUSTOMER_EMAIL)));
    }

    @Test
    void merchantCanSubscribeToOwnMerchantTopic() {
        stubUser(MERCHANT_EMAIL, User.Role.MERCHANT, 3L);

        assertDoesNotThrow(() ->
                preSend("/topic/merchant/3", principal(MERCHANT_EMAIL)));
    }

    @Test
    void merchantCannotSubscribeToAnotherMerchantsTopic() {
        stubUser(MERCHANT_EMAIL, User.Role.MERCHANT, 3L);

        assertThrows(IllegalArgumentException.class, () ->
                preSend("/topic/merchant/99", principal(MERCHANT_EMAIL)));
    }

    @Test
    void orderPartyCanSubscribeToOrderTopic() {
        stubUser(CUSTOMER_EMAIL, User.Role.CUSTOMER, 1L);
        User customer = User.builder().id(1L).email(CUSTOMER_EMAIL)
                .role(User.Role.CUSTOMER).build();
        Order order = Order.builder().id(5L).customer(customer).build();
        when(orderRepository.findById(5L)).thenReturn(Optional.of(order));

        assertDoesNotThrow(() ->
                preSend("/topic/order/5", principal(CUSTOMER_EMAIL)));
    }

    @Test
    void nonPartyCannotSubscribeToOrderTopic() {
        stubUser(CUSTOMER_EMAIL, User.Role.CUSTOMER, 1L);
        User someoneElse = User.builder().id(999L).email("other@test.com")
                .role(User.Role.CUSTOMER).build();
        Order order = Order.builder().id(5L).customer(someoneElse).build();
        when(orderRepository.findById(5L)).thenReturn(Optional.of(order));

        assertThrows(IllegalArgumentException.class, () ->
                preSend("/topic/order/5", principal(CUSTOMER_EMAIL)));
    }

    @Test
    void subscribingToOrderTopicForMissingOrderIsRejected() {
        stubUser(CUSTOMER_EMAIL, User.Role.CUSTOMER, 1L);
        when(orderRepository.findById(anyLong())).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class, () ->
                preSend("/topic/order/404", principal(CUSTOMER_EMAIL)));
    }

    @Test
    void onlyTheCustomerMayFollowTheDriver() {
        Order order = Order.builder().id(5L)
                .customer(User.builder().id(1L).build())
                .merchant(User.builder().id(3L).build())
                .build();
        when(orderRepository.findById(5L)).thenReturn(Optional.of(order));

        stubUser(CUSTOMER_EMAIL, User.Role.CUSTOMER, 1L);
        assertDoesNotThrow(() ->
                preSend("/topic/driver-position/5", principal(CUSTOMER_EMAIL)));
        assertThrows(IllegalArgumentException.class, () ->
                preSend("/topic/driver-position/404", principal(CUSTOMER_EMAIL)));

        // The store may hear the order's news, but not where the driver is.
        stubUser(MERCHANT_EMAIL, User.Role.MERCHANT, 3L);
        assertDoesNotThrow(() ->
                preSend("/topic/order/5", principal(MERCHANT_EMAIL)));
        assertThrows(IllegalArgumentException.class, () ->
                preSend("/topic/driver-position/5", principal(MERCHANT_EMAIL)));
    }

    @Test
    void theReceiverOfAPhoneOrderMayFollowTheDriver() {
        when(orderRepository.findById(5L)).thenReturn(Optional.of(Order.builder().id(5L)
                .offlineCustomerPhone("+96170000008")
                .merchant(User.builder().id(3L).build())
                .build()));
        when(userRepository.findByEmail(CUSTOMER_EMAIL)).thenReturn(Optional.of(User.builder()
                .id(8L).email(CUSTOMER_EMAIL).role(User.Role.CUSTOMER).phone("+96170000008").build()));
        assertDoesNotThrow(() ->
                preSend("/topic/driver-position/5", principal(CUSTOMER_EMAIL)));

        when(userRepository.findByEmail(CUSTOMER_EMAIL)).thenReturn(Optional.of(User.builder()
                .id(1L).email(CUSTOMER_EMAIL).role(User.Role.CUSTOMER).phone("+96170000001").build()));
        assertThrows(IllegalArgumentException.class, () ->
                preSend("/topic/driver-position/5", principal(CUSTOMER_EMAIL)));
    }

    @Test
    void unrecognizedDestinationStillFailsClosed() {
        stubUser(CUSTOMER_EMAIL, User.Role.CUSTOMER, 1L);

        assertThrows(IllegalArgumentException.class, () ->
                preSend("/topic/some-future-topic", principal(CUSTOMER_EMAIL)));
    }

    // ───────────────────────── SEND ─────────────────────────

    private void send(String destination, Authentication principal) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SEND);
        if (destination != null) {
            accessor.setDestination(destination);
        }
        accessor.setLeaveMutable(true);
        if (principal != null) {
            accessor.setUser(principal);
        }
        interceptor.preSend(
                MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders()),
                mock(MessageChannel.class));
    }

    @Test
    void clientsCannotPublishToBrokerDestinations() {
        for (String destination : List.of("/topic/driver/5", "/topic/order/1",
                "/topic/admin/disputes", "/queue/anything", "/application/x")) {
            assertThrows(IllegalArgumentException.class,
                    () -> send(destination, principal(ADMIN_EMAIL)), destination);
        }
        assertThrows(IllegalArgumentException.class,
                () -> send(null, principal(DRIVER_EMAIL)));
    }

    @Test
    void authenticatedClientCanSendToApplicationHandlers() {
        assertDoesNotThrow(() ->
                send("/app/driver.location", principal(DRIVER_EMAIL)));
    }

    @Test
    void unauthenticatedClientCannotSendAnything() {
        assertThrows(IllegalArgumentException.class,
                () -> send("/app/driver.location", null));
    }

    @Test
    void aConnectionWhosePasswordChangedIsClosedOnItsNextStep() {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        accessor.setDestination("/topic/exchange-rate");
        accessor.setSessionId("s1");
        accessor.setUser(principal(CUSTOMER_EMAIL));
        java.util.Map<String, Object> attributes = new java.util.HashMap<>();
        attributes.put("faster.token", "old-token");
        attributes.put("faster.checkedAt", 0L);
        accessor.setSessionAttributes(attributes);
        accessor.setLeaveMutable(true);
        org.mockito.Mockito.when(jwtAuthenticationSupport.authenticate("old-token"))
                .thenThrow(new JwtAuthenticationSupport.AuthRejected("Password changed", false));

        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> interceptor.preSend(MessageBuilder.createMessage(new byte[0],
                        accessor.getMessageHeaders()), mock(MessageChannel.class)));
        org.mockito.Mockito.verify(liveSessions).close("s1");
    }

    @Test
    void aRecentlyCheckedConnectionIsNotCheckedAgain() {
        stubUser(CUSTOMER_EMAIL, User.Role.CUSTOMER, 1L);
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        accessor.setDestination("/topic/exchange-rate");
        accessor.setUser(principal(CUSTOMER_EMAIL));
        java.util.Map<String, Object> attributes = new java.util.HashMap<>();
        attributes.put("faster.token", "token");
        attributes.put("faster.checkedAt", System.currentTimeMillis());
        accessor.setSessionAttributes(attributes);
        accessor.setLeaveMutable(true);

        assertDoesNotThrow(() -> interceptor.preSend(MessageBuilder.createMessage(new byte[0],
                accessor.getMessageHeaders()), mock(MessageChannel.class)));
        org.mockito.Mockito.verifyNoInteractions(jwtAuthenticationSupport);
    }

    // ───────────────────────── The chat of an order ─────────────────────────

    private void chatOrder(Order.OrderStatus status, Long driverId) {
        lenient().when(orderRepository.findById(50L)).thenReturn(Optional.of(Order.builder()
                .id(50L).status(status)
                .customer(User.builder().id(1L).build())
                .merchant(User.builder().id(3L).build())
                .driver(driverId == null ? null : User.builder().id(driverId).build())
                .build()));
    }

    @Test
    void onlyTheDriverOfNowAndTheCustomerHearTheChat() {
        stubUser(CUSTOMER_EMAIL, User.Role.CUSTOMER, 1L);
        stubUser(DRIVER_EMAIL, User.Role.DRIVER, 2L);
        stubUser(MERCHANT_EMAIL, User.Role.MERCHANT, 3L);
        chatOrder(Order.OrderStatus.PICKED_UP, 2L);

        assertDoesNotThrow(() -> preSend("/topic/chat/50/2", principal(CUSTOMER_EMAIL)));
        assertDoesNotThrow(() -> preSend("/topic/chat/50/2", principal(DRIVER_EMAIL)));
        assertThrows(IllegalArgumentException.class,
                () -> preSend("/topic/chat/50/2", principal(MERCHANT_EMAIL)));

        // Another driver has taken over.
        chatOrder(Order.OrderStatus.ACCEPTED, 6L);
        assertThrows(IllegalArgumentException.class,
                () -> preSend("/topic/chat/50/2", principal(DRIVER_EMAIL)));
        assertThrows(IllegalArgumentException.class,
                () -> preSend("/topic/chat/50/6", principal(DRIVER_EMAIL)));
        assertThrows(IllegalArgumentException.class,
                () -> preSend("/topic/chat/50/2", principal(CUSTOMER_EMAIL)));
    }

    // An admin reads a chat only after a reported problem, and it is noted:
    // ChatService.readAsAdmin. A pattern would bring the chats along.
    @Test
    void anAdminHearsEveryTopicExceptTheChats() {
        stubUser(ADMIN_EMAIL, User.Role.ADMIN, 4L);
        chatOrder(Order.OrderStatus.PICKED_UP, 2L);

        for (String topic : List.of("/topic/order/50", "/topic/driver/2", "/topic/merchant/3",
                "/topic/driver-position/50", "/topic/admin/driver-debts", "/topic/admin/disputes")) {
            assertDoesNotThrow(() -> preSend(topic, principal(ADMIN_EMAIL)), topic);
        }
        for (String topic : List.of("/topic/chat/50/2", "/topic/chat/**", "/topic/**", "/**",
                "/topic/*/50/2", "/topic/ch?t/50/2", "/topic/{a}/{b}/{c}", "/topic/order/**",
                "/topic/admin/../chat/50/2", "/topic/some-future-topic")) {
            assertThrows(IllegalArgumentException.class,
                    () -> preSend(topic, principal(ADMIN_EMAIL)), topic);
        }
    }

    @Test
    void theChatOfAnEndedOrderAndBrokenNamesAreRefused() {
        stubUser(CUSTOMER_EMAIL, User.Role.CUSTOMER, 1L);
        for (Order.OrderStatus status : List.of(Order.OrderStatus.DELIVERED,
                Order.OrderStatus.CANCELLED, Order.OrderStatus.DISPUTED)) {
            chatOrder(status, 2L);
            assertThrows(IllegalArgumentException.class,
                    () -> preSend("/topic/chat/50/2", principal(CUSTOMER_EMAIL)));
        }
        chatOrder(Order.OrderStatus.PENDING, null);
        for (String topic : List.of("/topic/chat/50/2", "/topic/chat/50", "/topic/chat/50/2/3",
                "/topic/chat//2", "/topic/chat/50/", "/topic/chat/*/2", "/topic/chat/50/**")) {
            assertThrows(IllegalArgumentException.class,
                    () -> preSend(topic, principal(CUSTOMER_EMAIL)));
        }
    }
}
