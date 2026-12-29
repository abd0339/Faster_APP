package com.faster.backend.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import com.faster.backend.dto.AdminUserResponse;
import com.faster.backend.dto.ChatView;
import com.faster.backend.dto.OrderOverview;
import com.faster.backend.entity.DriverTag;
import com.faster.backend.entity.LedgerEntry;
import com.faster.backend.entity.Order;
import com.faster.backend.entity.Order.OrderStatus;
import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.exception.ForbiddenException;
import com.faster.backend.repository.ChatRepository;
import com.faster.backend.repository.OrderRepository;
import com.faster.backend.repository.UserRepository;
import com.faster.backend.service.AdminService;
import com.faster.backend.service.ChatService;
import com.faster.backend.service.LedgerService;
import com.faster.backend.service.OrderFeedbackService;
import com.faster.backend.service.OrderOverviewService;
import com.faster.backend.service.OrderService;

/** The people of an order: their chat, their reviews and what they owe. */
@RealDatabase
class OrderPeopleDatabaseTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private TransactionTemplate transaction;
    @Autowired private OrderService orderService;
    @Autowired private OrderRepository orders;
    @Autowired private UserRepository users;
    @Autowired private ChatService chat;
    @Autowired private ChatRepository chats;
    @Autowired private OrderFeedbackService feedback;
    @Autowired private OrderOverviewService overview;
    @Autowired private AdminService admin;
    @Autowired private LedgerService ledger;

    private User store;
    private User customer;
    private User driver;
    private User otherDriver;
    private User boss;

    @BeforeEach
    void people() {
        store = users.save(person(User.Role.MERCHANT, "Al Jem3a Bakery").build());
        customer = users.save(person(User.Role.CUSTOMER, "Rana Khoury").build());
        driver = users.save(person(User.Role.DRIVER, "Samir Haddad").vehicleType("MOTO")
                .verificationStatus(User.DriverVerificationStatus.APPROVED).build());
        otherDriver = users.save(person(User.Role.DRIVER, "Omar Said")
                .verificationStatus(User.DriverVerificationStatus.APPROVED).build());
        boss = users.save(person(User.Role.ADMIN, "Boss").build());
    }

    private static User.UserBuilder person(User.Role role, String name) {
        long unique = System.nanoTime();
        return User.builder().fullName(name).phone("+961" + unique)
                .email(unique + "@test.invalid").password("x").role(role);
    }

    private Order order(OrderStatus status) {
        return orders.save(Order.builder().trackingCode("P" + System.nanoTime()).merchant(store)
                .customer(customer).driver(status == OrderStatus.PENDING ? null : driver)
                .orderType(Order.OrderType.LOGISTICS).status(status).totalPrice(new BigDecimal("20.00"))
                .merchantCommission(new BigDecimal("2.00"))
                .deliveryFee(new BigDecimal("3.00")).grandTotal(new BigDecimal("23.00"))
                .deliveredAt(status == OrderStatus.DELIVERED ? LocalDateTime.now() : null).build());
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }

    private List<String> texts(Order order, User reader) {
        return chat.read(order.getId(), reader, 0).messages().stream().map(ChatView.Message::text).toList();
    }

    // ─── Chat ─────────────────────────────────────────

    @Test
    void theDriverAndTheCustomerWriteToEachOther() {
        Order order = order(OrderStatus.ACCEPTED);
        ChatView.Message hello = chat.send(order.getId(), driver, key(), "  I am at the store\u0000 ");
        assertThat(hello.text()).isEqualTo("I am at the store");
        chat.send(order.getId(), customer, key(), "شكراً");

        ChatView forCustomer = chat.read(order.getId(), customer, 0);
        assertThat(forCustomer.open()).isTrue();
        assertThat(forCustomer.topic()).isEqualTo("/topic/chat/" + order.getId() + "/" + driver.getId());
        assertThat(forCustomer.otherName()).isEqualTo("Samir Haddad");
        // The last name of a customer is not for the driver.
        assertThat(chat.read(order.getId(), driver, 0).otherName()).isEqualTo("Rana");
        assertThat(forCustomer.messages()).hasSize(2);
        assertThat(forCustomer.unread()).isEqualTo(1);
        assertThat(chat.read(order.getId(), customer, hello.id()).messages()).hasSize(1);

        // Reading: never past the newest message, and never back.
        assertThat(chat.read(order.getId(), driver, 0).otherRead()).isZero();
        chat.markRead(order.getId(), customer, Long.MAX_VALUE);
        long read = chat.read(order.getId(), driver, 0).otherRead();
        assertThat(read).isEqualTo(forCustomer.messages().get(1).id());
        chat.markRead(order.getId(), customer, hello.id());
        assertThat(chat.read(order.getId(), driver, 0).otherRead()).isEqualTo(read);
        assertThat(chat.read(order.getId(), customer, 0).unread()).isZero();
    }

    @Test
    void theSameMessageSentTwiceIsSavedOnce() {
        Order order = order(OrderStatus.PICKED_UP);
        String key = key();
        List<CompletableFuture<ChatView.Message>> tries = List.of(
                CompletableFuture.supplyAsync(() -> chat.send(order.getId(), driver, key, "At the door")),
                CompletableFuture.supplyAsync(() -> chat.send(order.getId(), driver, key, "At the door")),
                CompletableFuture.supplyAsync(() -> chat.send(order.getId(), driver, key, "At the door")));
        assertThat(tries.stream().map(CompletableFuture::join).map(ChatView.Message::id).distinct()).hasSize(1);
        assertThat(texts(order, customer)).containsExactly("At the door");
    }

    @Test
    void nobodyElseCanReadOrWrite() {
        Order order = order(OrderStatus.ACCEPTED);
        chat.send(order.getId(), customer, key(), "Blue door");
        for (User stranger : List.of(store, otherDriver, boss)) {
            assertThatThrownBy(() -> chat.read(order.getId(), stranger, 0)).isInstanceOf(ForbiddenException.class);
            assertThatThrownBy(() -> chat.send(order.getId(), stranger, key(), "Hi"))
                    .isInstanceOf(ForbiddenException.class);
            assertThatThrownBy(() -> chat.markRead(order.getId(), stranger, 1))
                    .isInstanceOf(ForbiddenException.class);
        }
    }

    @Test
    void theChatClosesForBothWhenTheOrderEnds() {
        for (OrderStatus end : List.of(OrderStatus.DELIVERED, OrderStatus.CANCELLED, OrderStatus.DISPUTED)) {
            Order order = order(OrderStatus.PICKED_UP);
            chat.send(order.getId(), customer, key(), "Third floor");
            jdbc.update("UPDATE orders SET status = ? WHERE id = ?", end.name(), order.getId());
            for (User side : List.of(driver, customer)) {
                ChatView view = chat.read(order.getId(), side, 0);
                assertThat(view.open()).isFalse();
                assertThat(view.messages()).isEmpty();
                assertThat(view.topic()).isNull();
                assertThatThrownBy(() -> chat.send(order.getId(), side, key(), "Hello?"))
                        .isInstanceOf(BusinessException.class).hasMessageContaining("closed");
            }
        }
    }

    // The message comes first or the delivery does, never a message after it.
    @Test
    void theEndOfAnOrderWaitsForAMessageThatIsBeingSaved() throws Exception {
        Order order = order(OrderStatus.PICKED_UP);
        CompletableFuture<Integer> delivered = transaction.execute(status -> {
            chat.send(order.getId(), customer, key(), "Ring twice");
            CompletableFuture<Integer> end = CompletableFuture.supplyAsync(() -> jdbc.update(
                    "UPDATE orders SET status = 'DELIVERED' WHERE id = ?", order.getId()));
            assertThatThrownBy(() -> end.get(500, TimeUnit.MILLISECONDS))
                    .isInstanceOf(java.util.concurrent.TimeoutException.class);
            return end;
        });
        assertThat(delivered.get(10, TimeUnit.SECONDS)).isEqualTo(1);
    }

    @Test
    void aNewDriverStartsWithAnEmptyChat() {
        Order order = order(OrderStatus.ACCEPTED);
        chat.send(order.getId(), customer, key(), "The code of the gate is 12");
        orderService.updateStatus(order.getId(), OrderStatus.CANCELLED, driver.getId(), null); // the driver leaves
        assertThatThrownBy(() -> chat.read(order.getId(), driver, 0)).isInstanceOf(ForbiddenException.class);
        assertThat(chat.read(order.getId(), customer, 0).open()).isFalse();

        orderService.acceptOrder(otherDriver.getId(), order.getId());
        assertThat(texts(order, otherDriver)).isEmpty();
        chat.send(order.getId(), otherDriver, key(), "I take over");
        assertThat(texts(order, customer)).containsExactly("I take over");
    }

    @Test
    void tooManyMessagesAreRefused() {
        Order order = order(OrderStatus.ACCEPTED);
        for (int i = 0; i < 20; i++) {
            chat.send(order.getId(), driver, key(), "Message " + i);
        }
        assertThatThrownBy(() -> chat.send(order.getId(), driver, key(), "One more"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("too fast");
        chat.send(order.getId(), customer, key(), "Stop, please"); // has their own limit
    }

    @Test
    void theReceiverOfAPhoneOrderCanChat() {
        Order order = orders.save(Order.builder().trackingCode("P" + System.nanoTime()).merchant(store)
                .offlineCustomerPhone("+96171234567").driver(driver).status(OrderStatus.ACCEPTED)
                .orderType(Order.OrderType.LOGISTICS).totalPrice(BigDecimal.TEN).build());
        assertThatThrownBy(() -> chat.read(order.getId(), customer, 0)).isInstanceOf(ForbiddenException.class);
        assertThat(chat.read(order.getId(), driver, 0).open()).isFalse(); // nobody with the app

        jdbc.update("UPDATE users SET phone = 'x' || id WHERE phone = '+96171234567'");
        User receiver = users.save(person(User.Role.CUSTOMER, "Maya").phone("+96171234567").build());
        chat.send(order.getId(), receiver, key(), "I am home");
        assertThat(texts(order, driver)).containsExactly("I am home");
        assertThat(overview.of(order.getId(), receiver).phoneShared()).isNull();
        jdbc.update("UPDATE users SET phone = 'x' || id WHERE id = ?", receiver.getId());
    }

    @Test
    void anAdminReadsAChatOnlyAfterAReportAndItIsNoted() {
        Order order = order(OrderStatus.PICKED_UP);
        chat.send(order.getId(), driver, key(), "Give me 10 dollars more");
        assertThatThrownBy(() -> chat.readAsAdmin(order.getId(), boss.getId()))
                .isInstanceOf(BusinessException.class);

        orderService.disputeOrder(order.getId(), "Asked for more money", customer.getId());
        assertThat(chat.readAsAdmin(order.getId(), boss.getId())).singleElement().satisfies(message -> {
            assertThat(message.sender()).isEqualTo("Samir Haddad");
            assertThat(message.fromDriver()).isTrue();
        });
        assertThat(jdbc.queryForObject("SELECT count(*) FROM chat_openings WHERE order_id = ? AND admin_id = ?",
                Integer.class, order.getId(), boss.getId())).isEqualTo(1);
    }

    @Test
    void messagesAreDeletedAfterFourteenDays() {
        Order order = order(OrderStatus.PICKED_UP);
        chat.send(order.getId(), driver, key(), "Old");
        chat.send(order.getId(), driver, key(), "New");
        chat.markRead(order.getId(), customer, Long.MAX_VALUE);
        jdbc.update("UPDATE chat_messages SET created_at = now() - interval '15 days' WHERE order_id = ? AND text = 'Old'",
                order.getId());
        chat.deleteOldChats();
        assertThat(texts(order, customer)).containsExactly("New");
    }

    // ─── Phone number and rate ────────────────────────

    @Test
    void anOrderKeepsTheRateOfItsDayAndHidesTheNumber() {
        store.setStoreLatitude(33.8938);
        store.setStoreLongitude(35.5018);
        users.save(store);
        jdbc.update("UPDATE exchange_rate SET usd_to_lbp_rate = 89500 WHERE id = 1");
        Order ride = orderService.createMobilityOrder(customer.getId(), null, 33.89, 35.50, "A",
                33.90, 35.51, "B", null, null, false);
        jdbc.update("UPDATE exchange_rate SET usd_to_lbp_rate = 95000 WHERE id = 1");
        assertThat(orders.findById(ride.getId()).orElseThrow().getExchangeRate()).isEqualByComparingTo("89500");
        jdbc.update("UPDATE exchange_rate SET usd_to_lbp_rate = 89500 WHERE id = 1");

        orderService.acceptOrder(driver.getId(), ride.getId());
        assertThat(orderService.getDriverOrders(driver.getId(), Long.MAX_VALUE, 5).get(0).getCustomerPhone()).isNull();
        assertThatThrownBy(() -> orderService.sharePhone(ride.getId(), driver.getId(), true))
                .isInstanceOf(ForbiddenException.class);
        orderService.sharePhone(ride.getId(), customer.getId(), true);
        assertThat(orderService.getDriverOrders(driver.getId(), Long.MAX_VALUE, 5).get(0).getCustomerPhone())
                .isEqualTo(customer.getPhone());
        orderService.updateStatus(ride.getId(), OrderStatus.PICKED_UP, driver.getId(), null);
        orderService.updateStatus(ride.getId(), OrderStatus.DELIVERED, driver.getId(), null);
        assertThatThrownBy(() -> orderService.sharePhone(ride.getId(), customer.getId(), false))
                .isInstanceOf(BusinessException.class);
        assertThat(orders.findById(ride.getId()).orElseThrow().getPhoneShared()).isTrue();
    }

    // ─── Reviews and the driver's profile ─────────────

    @Test
    void theStoreAndTheDriverAreReviewedOneAfterTheOther() {
        Order order = order(OrderStatus.DELIVERED);
        OrderOverview before = overview.of(order.getId(), customer);
        assertThat(before.reviewStore()).isTrue();
        assertThat(before.reviewDriver()).isTrue();

        feedback.reviewStore(order.getId(), customer.getId(), null, null); // skipped
        assertThat(overview.of(order.getId(), customer).reviewStore()).isFalse();
        assertThat(overview.of(order.getId(), customer).reviewDriver()).isTrue();

        feedback.reviewDriver(order.getId(), customer.getId(), 5,
                Set.of(DriverTag.FRIENDLY, DriverTag.ON_TIME), null);
        OrderOverview after = overview.of(order.getId(), customer);
        assertThat(after.reviewDriver()).isFalse();
        assertThat(after.driver().averageRating()).isEqualTo(5.0);
        assertThat(after.driver().finishedOrders()).isEqualTo(1);
        assertThat(after.driver().phone()).isNull();
        assertThat(after.driver().compliments()).extracting(OrderFeedbackService.Compliment::tag)
                .containsExactlyInAnyOrder(DriverTag.FRIENDLY, DriverTag.ON_TIME);
        assertThatThrownBy(() -> feedback.reviewDriver(order.getId(), customer.getId(), 1, null, "Changed my mind"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void aBadReviewNeedsAReasonAndReachesTheAdmin() {
        Order order = order(OrderStatus.DELIVERED);
        assertThatThrownBy(() -> feedback.reviewDriver(order.getId(), customer.getId(), 2, null, " "))
                .hasMessageContaining("what went wrong");
        assertThatThrownBy(() -> feedback.reviewDriver(order.getId(), customer.getId(), 2,
                Set.of(DriverTag.FRIENDLY), null)).hasMessageContaining("do not go with");
        assertThatThrownBy(() -> feedback.reviewDriver(order.getId(), otherDriver.getId(), 5, null, null))
                .isInstanceOf(ForbiddenException.class);
        feedback.reviewDriver(order.getId(), customer.getId(), 2, Set.of(DriverTag.LATE), null);

        assertThat(feedback.getAllFeedbackForAdmin()).filteredOn(f -> f.getOrderId().equals(order.getId()))
                .singleElement().satisfies(f -> {
                    assertThat(f.getDriverTags()).containsExactly("LATE");
                    assertThat(f.getDriverThumbsUp()).isFalse();
                    assertThat(f.getDriverName()).isEqualTo("Samir Haddad");
                });
        assertThat(overview.of(order.getId(), customer).driver().compliments()).isEmpty();
        // Its chat may be read now.
        assertThat(chat.readAsAdmin(order.getId(), boss.getId())).isEmpty();
    }

    @Test
    void aFullySkippedReviewIsNotShownToTheAdmin() {
        Order order = order(OrderStatus.DELIVERED);
        feedback.reviewStore(order.getId(), customer.getId(), null, null);
        feedback.reviewDriver(order.getId(), customer.getId(), null, null, null);
        assertThat(feedback.getAllFeedbackForAdmin()).noneMatch(f -> f.getOrderId().equals(order.getId()));
        assertThat(overview.of(order.getId(), customer).reviewDriver()).isFalse();
    }

    @Test
    void twoTapsAtOnceMakeOneReview() {
        Order order = order(OrderStatus.DELIVERED);
        List<CompletableFuture<Void>> taps = List.of(
                CompletableFuture.runAsync(() -> feedback.reviewStore(order.getId(), customer.getId(), 4, "Good")),
                CompletableFuture.runAsync(() -> feedback.reviewDriver(order.getId(), customer.getId(), 4, null, null)));
        taps.forEach(CompletableFuture::join);
        assertThat(jdbc.queryForObject("SELECT merchant_stars + driver_stars FROM order_feedback WHERE order_id = ?",
                Integer.class, order.getId())).isEqualTo(8);
    }

    // ─── What a store owes ────────────────────────────

    private AdminUserResponse storeForAdmin() {
        return admin.getUsersByRole(User.Role.MERCHANT).stream()
                .filter(user -> user.getId().equals(store.getId())).findFirst().orElseThrow();
    }

    @Test
    void theAdminSeesAndClosesTheCommissionOfAStore() {
        order(OrderStatus.DELIVERED);
        assertThat(storeForAdmin().getDebtAmount()).isEqualByComparingTo("0");
        assertThat(storeForAdmin().getCommissionToday()).isEqualByComparingTo("2.00");

        ledger.recordMerchantDailyCommission(store, LocalDate.now().plusDays(1));
        assertThat(storeForAdmin().getDebtAmount()).isEqualByComparingTo("2.00");
        assertThat(storeForAdmin().getCommissionToday()).isEqualByComparingTo("0");
        assertThat(ledger.getStoreDebtSummary(store.getId())).containsEntry("currentDebt", new BigDecimal("2.00"));
        assertThat(admin.getLedgerSummary().storesOwe()).isGreaterThanOrEqualTo(new BigDecimal("2.00"));

        ledger.settleMerchantCommission(store.getId(), new BigDecimal("1.50"), "OMT-1", boss.getId());
        assertThat(storeForAdmin().getDebtAmount()).isEqualByComparingTo("0.50");

        List<LedgerEntry> payments = admin.getFullLedger(Long.MAX_VALUE, 50, User.Role.MERCHANT,
                LedgerEntry.Kind.PAYMENT, store.getId());
        assertThat(payments).singleElement().satisfies(entry -> {
            assertThat(entry.userName()).isEqualTo("Al Jem3a Bakery");
            assertThat(entry.userRole()).isEqualTo(User.Role.MERCHANT);
            assertThat(entry.getPaymentReference()).isEqualTo("OMT-1");
        });
        assertThat(admin.getFullLedger(Long.MAX_VALUE, 50, null, null, store.getId())).hasSize(2);
        assertThat(admin.getFullLedger(Long.MAX_VALUE, 50, User.Role.DRIVER, null, store.getId())).isEmpty();
    }
}
