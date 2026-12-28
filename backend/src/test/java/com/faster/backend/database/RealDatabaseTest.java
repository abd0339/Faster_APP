package com.faster.backend.database;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.math.BigDecimal;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.LongStream;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import com.faster.backend.controller.TwilioWebhookController;
import com.faster.backend.dto.OrderSummary;
import com.faster.backend.entity.Category;
import com.faster.backend.entity.Item;
import com.faster.backend.entity.MessageLog;
import com.faster.backend.entity.Offer;
import com.faster.backend.entity.Order;
import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.repository.CategoryRepository;
import com.faster.backend.repository.ItemRepository;
import com.faster.backend.repository.MessageLogRepository;
import com.faster.backend.repository.OfferRepository;
import com.faster.backend.repository.OrderRepository;
import com.faster.backend.repository.UserRepository;
import com.faster.backend.service.CategoryService;
import com.faster.backend.service.DriverService;
import com.faster.backend.service.ItemService;
import com.faster.backend.service.LocationService;
import com.faster.backend.service.OrderRequests;
import com.faster.backend.service.OrderService;
import com.faster.backend.service.UntakenOrders;

/**
 * Starts the whole backend on a real PostgreSQL and Redis, with nothing that
 * could send a message. Runs only when TEST_DB_URL is set, as in the pipeline:
 * TEST_DB_URL, DB_USERNAME, DB_PASSWORD, REDIS_HOST and REDIS_PORT of an empty
 * test database.
 */
@EnabledIfEnvironmentVariable(named = "TEST_DB_URL", matches = "jdbc:postgresql:.+")
@SpringBootTest(properties = {
        "spring.datasource.url=${TEST_DB_URL}",
        "app.jwt.secret=only-for-tests-only-for-tests-only-for-tests-only-for-tests",
        "app.upload.dir=target/test-uploads",
        "app.private-upload.dir=target/test-private-uploads",
        "firebase.service-account-path=",
        "twilio.account-sid=",
        "twilio.auth-token=only-for-tests",
        "twilio.whatsapp.order-placed-sid=HXplaced",
        "app.base.url=https://faster.test",
        "spring.mail.host=localhost",
        "spring.mail.username="
})
class RealDatabaseTest {

    @Autowired private DataSource dataSource;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private OrderService orderService;
    @Autowired private OrderRepository orders;
    @Autowired private UserRepository users;
    @Autowired private LocationService locations;
    @Autowired private CategoryRepository categories;
    @Autowired private ItemRepository items;
    @Autowired private OfferRepository offers;
    @Autowired private ItemService itemService;
    @Autowired private CategoryService categoryService;
    @Autowired private TransactionTemplate transaction;
    @Autowired private OrderRequests orderRequests;
    @Autowired private DriverService driverService;
    @Autowired private UntakenOrders untakenOrders;
    @Autowired private MessageLogRepository messageLogs;
    @Autowired private RestTemplate restTemplate;
    @Autowired private TwilioWebhookController twilioWebhook;

    // The start itself proves the rest: Hibernate compares every table with
    // the code and stops when a column is missing.
    @Test
    void anEmptyDatabaseGetsItsTables() {
        assertEquals(1, jdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE version = '1' AND success", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM exchange_rate", Integer.class));
    }

    // The live database had its tables long before Flyway.
    @Test
    void aDatabaseFromBeforeFlywayKeepsItsData() throws Exception {
        jdbc.execute("DROP SCHEMA IF EXISTS before_flyway CASCADE");
        jdbc.execute("CREATE SCHEMA before_flyway");
        try (Connection connection = dataSource.getConnection()) {
            connection.setSchema("before_flyway");
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/migration/V1__first_schema.sql"));
            JdbcTemplate old = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            old.update("UPDATE exchange_rate SET usd_to_lbp_rate = 90000");
            old.update("INSERT INTO users (id, full_name, phone, email, password, role)"
                    + " VALUES (1, 'Store', '+96170000001', 'a@test.invalid', 'x', 'MERCHANT')");
            old.update("INSERT INTO orders (id, tracking_code, merchant_id, status, order_type, total_price,"
                    + " updated_at, hidden_by_customer, hidden_by_merchant) VALUES"
                    + " (1, 'A', 1, 'PREPARING', 'LOGISTICS', 1, now(), false, false),"
                    + " (2, 'B', 1, 'ACCEPTED', 'LOGISTICS', 1, now(), false, false)");

            Flyway.configure().dataSource(dataSource).schemas("before_flyway")
                    .baselineOnMigrate(true).baselineVersion("1").load().migrate();

            assertEquals("BASELINE", old.queryForObject(
                    "SELECT type FROM flyway_schema_history WHERE version = '1'", String.class));
            assertEquals(90000, old.queryForObject(
                    "SELECT usd_to_lbp_rate FROM exchange_rate", Integer.class));
            // An order in work on the day of the update.
            assertEquals(List.of(1L), old.queryForList(
                    "SELECT id FROM orders WHERE store_started_at IS NOT NULL", Long.class));
            connection.setSchema("public");
        }
        jdbc.execute("DROP SCHEMA before_flyway CASCADE");
    }

    // Only a real database can show that the locks work.
    @Test
    void onlyOneOfTwoDriversGetsTheOrder() throws Exception {
        for (int round = 0; round < 10; round++) {
            Long order = orders.save(Order.builder()
                    .trackingCode("TEST-" + System.nanoTime())
                    .totalPrice(BigDecimal.TEN).build()).getId();
            List<Long> winners = Collections.synchronizedList(new ArrayList<>());

            atTheSameMoment(List.of(newDriver(), newDriver()).stream().<Runnable>map(driver -> () -> {
                orderService.acceptOrder(driver, order);
                winners.add(driver);
            }).toList());

            assertEquals(1, winners.size());
            assertEquals(winners.get(0), jdbc.queryForObject(
                    "SELECT driver_id FROM orders WHERE id = ?", Long.class, order));
        }
    }

    // A customer cancels while a driver accepts: one of them wins, never both.
    @Test
    void anOrderIsCancelledOrTakenButNotBoth() throws Exception {
        for (int round = 0; round < 10; round++) {
            User customer = users.save(person(User.Role.CUSTOMER).build());
            Long driver = newDriver();
            Long order = orders.save(Order.builder().trackingCode("TEST-" + System.nanoTime())
                    .customer(customer).totalPrice(BigDecimal.TEN).build()).getId();
            List<String> winners = Collections.synchronizedList(new ArrayList<>());

            atTheSameMoment(List.of(
                    () -> {
                        orderService.acceptOrder(driver, order);
                        winners.add("ACCEPTED");
                    },
                    () -> {
                        orderService.cancelOrderByCustomer(order, customer.getId());
                        winners.add("CANCELLED");
                    }));

            assertEquals(1, winners.size());
            assertEquals(winners.get(0), jdbc.queryForObject(
                    "SELECT status FROM orders WHERE id = ?", String.class, order));
        }
    }

    @Test
    void waitingOrdersEndAfterAnHourAndAnOrderCanLoseItsDriver() {
        Long driver = newDriver();
        Order order = Order.builder().trackingCode("TEST-" + System.nanoTime())
                .pickupLat(33.9).pickupLng(35.5).deliveryFee(BigDecimal.ONE)
                .totalPrice(BigDecimal.TEN).build();
        Long id = orders.save(order).getId();
        orderService.acceptOrder(driver, id);
        assertThrows(BusinessException.class, () -> driverService.goOffline(driver));

        orderService.updateStatus(id, Order.OrderStatus.CANCELLED, driver, null);
        assertEquals("PENDING", jdbc.queryForObject("SELECT status FROM orders WHERE id = ?"
                + " AND driver_id IS NULL AND accepted_at IS NULL", String.class, id));
        driverService.goOffline(driver);

        untakenOrders.close();
        assertEquals("PENDING", status(id));

        jdbc.update("UPDATE orders SET updated_at = updated_at - interval '61 minutes' WHERE id = ?", id);
        untakenOrders.close();
        assertEquals("CANCELLED", status(id));
        assertEquals("No driver was available.", jdbc.queryForObject(
                "SELECT cancel_reason FROM orders WHERE id = ?", String.class, id));
    }

    // The store cooked, its driver left: the customer cannot cancel, support is
    // told after an hour, and the next driver can collect it at once.
    @Test
    void aPreparedOrderWaitsForAnotherDriver() {
        User store = users.save(person(User.Role.MERCHANT).build());
        User customer = users.save(person(User.Role.CUSTOMER).build());
        Long driver = newDriver();
        Long id = orders.save(Order.builder().trackingCode("TEST-" + System.nanoTime())
                .merchant(store).customer(customer).pickupLat(33.9).pickupLng(35.5)
                .deliveryFee(BigDecimal.ONE).totalPrice(BigDecimal.TEN).build()).getId();
        orderService.acceptOrder(driver, id);
        orderService.updateStatus(id, Order.OrderStatus.PREPARING, store.getId(), null);
        orderService.updateStatus(id, Order.OrderStatus.CANCELLED, driver, null);

        assertThrows(BusinessException.class,
                () -> orderService.cancelOrderByCustomer(id, customer.getId()));
        untakenOrders.close();
        assertEquals("PENDING, support told: false", alert(id));
        later(id, 61);
        untakenOrders.close();
        assertEquals("PENDING, support told: true", alert(id));

        orderService.acceptOrder(driver, id);
        assertEquals("PREPARING", status(id));
        orderService.updateStatus(id, Order.OrderStatus.PICKED_UP, driver, null);
        assertEquals("PICKED_UP", status(id));
    }

    @Test
    void aPreparedOrderNobodyTakesEndsAfterTwoHours() {
        Long id = orders.save(Order.builder().trackingCode("TEST-" + System.nanoTime())
                .storeStartedAt(LocalDateTime.now()).totalPrice(BigDecimal.TEN).build()).getId();
        later(id, 119);
        untakenOrders.close();
        assertEquals("PENDING", status(id));
        later(id, 2);
        untakenOrders.close();
        assertEquals("CANCELLED", status(id));
    }

    private void later(Long order, int minutes) {
        jdbc.update("UPDATE orders SET updated_at = updated_at - ? * interval '1 minute' WHERE id = ?",
                minutes, order);
    }

    private String alert(Long order) {
        return jdbc.queryForObject("SELECT status || ', support told: ' || (no_driver_alert_at IS NOT NULL)"
                + " FROM orders WHERE id = ?", String.class, order);
    }

    private String status(Long order) {
        return jdbc.queryForObject("SELECT status FROM orders WHERE id = ?", String.class, order);
    }

    // 25 drivers were read and the busy ones removed afterwards, so a free one
    // a little further away was never found.
    @Test
    void busyDriversDoNotHideAFreeOne() {
        List<Long> drivers = LongStream.rangeClosed(900_001, 900_131).boxed().toList();
        Long free = drivers.get(130);
        try {
            for (Long driver : drivers) {
                // About 1 metre apart, the free one 1 km away.
                double lat = driver.equals(free) ? 33.910 : 33.900 + (driver - 900_000) * 0.00001;
                locations.driverOnline(driver, lat, 35.5, "PACKAGE", "MOTO", BigDecimal.ZERO);
                if (!driver.equals(free)) {
                    locations.markBusy(driver, 1L);
                }
            }

            assertEquals(List.of(free), locations.findCandidates(LocationService.Pool.PACKAGE,
                    33.9, 35.5, 3, 25, 10, c -> true).stream()
                    .map(LocationService.Candidate::driverId).toList());

            locations.clearBusy(drivers.get(3));
            locations.clearBusy(drivers.get(60));
            assertEquals(List.of(drivers.get(3), drivers.get(60)), locations.findCandidates(
                    LocationService.Pool.PACKAGE, 33.9, 35.5, 3, 25, 2, c -> true).stream()
                    .map(LocationService.Candidate::driverId).toList());
        } finally {
            drivers.forEach(driver -> {
                locations.clearBusy(driver);
                locations.driverOffline(driver);
            });
        }
    }

    // An order comes in while the store is saving a new name or title.
    @Test
    void editingDoesNotUndoWhatOrdersTook() {
        User store = users.save(person(User.Role.MERCHANT).build());
        Category category = categories.save(Category.builder().merchant(store).name("Food").build());
        Long item = items.save(Item.builder().merchant(store).category(category)
                .name("Bread").price(BigDecimal.ONE).stockQuantity(10).build()).getId();
        Long offer = offers.save(Offer.builder().merchant(store).title("Deal").build()).getId();

        transaction.executeWithoutResult(edit -> {
            Item openItem = items.findById(item).orElseThrow();
            Offer openOffer = offers.findById(offer).orElseThrow();
            CompletableFuture.runAsync(() -> transaction.executeWithoutResult(order -> {
                items.decrementStock(item, 3);
                offers.claimUse(offer);
            })).join();
            openItem.setName("Fresh bread");
            openOffer.setTitle("Big deal");
        });

        assertEquals("Fresh bread 7", jdbc.queryForObject(
                "SELECT name || ' ' || stock_quantity FROM items WHERE id = ?", String.class, item));
        assertEquals("Big deal 1", jdbc.queryForObject(
                "SELECT title || ' ' || usage_count FROM offers WHERE id = ?", String.class, offer));
    }

    // A store that has been open for a year.
    @Test
    void aLongHistoryIsReadInParts() {
        User store = users.save(person(User.Role.MERCHANT).build());
        jdbc.update("INSERT INTO orders (tracking_code, merchant_id, status, order_type, delivery_fee,"
                + " total_price, created_at, updated_at, hidden_by_customer, hidden_by_merchant)"
                + " SELECT 'LONG-' || ? || '-' || n, ?, CASE WHEN n % 10 = 0 THEN 'CANCELLED'"
                + " WHEN n > 9995 THEN 'PENDING' ELSE 'DELIVERED' END, 'LOGISTICS', 1.50, 10, now(), now(), false, false"
                + " FROM generate_series(1, 10000) n", store.getId(), store.getId());

        long start = System.nanoTime();
        List<Order> first = orderService.getMerchantOrders(store.getId(), Long.MAX_VALUE, 50);
        OrderSummary totals = orderService.getSummary(store.getId());
        long millis = (System.nanoTime() - start) / 1_000_000;
        System.out.println("First 50 of 10000 orders and the totals: " + millis + " ms");
        assertTrue(millis < 3000, millis + " ms");

        List<Order> second = orderService.getMerchantOrders(store.getId(), first.get(49).getId(), 50);
        assertEquals(50, first.size());
        assertEquals(50, second.size());
        assertEquals(first.get(49).getId() - 1, second.get(0).getId());
        assertEquals(500, orderService.getMerchantOrders(store.getId(), Long.MAX_VALUE, 100_000).size());
        assertEquals(4, totals.active());
        assertEquals(8996, totals.delivered());
        assertEquals(0, new BigDecimal("13494").compareTo(totals.deliveryFees()));
    }

    // "This could not be saved. Please check what you entered."
    @Test
    void whatIsInAnOfferCannotBeDeleted() {
        User store = users.save(person(User.Role.MERCHANT).build());
        Category cakes = categories.save(Category.builder().name("Cakes").merchant(store).build());
        Item cake = items.save(Item.builder().name("Cake").price(BigDecimal.TEN)
                .category(cakes).merchant(store).build());
        Category empty = categories.save(Category.builder().name("Drinks").merchant(store).build());
        Offer offer = offers.save(Offer.builder().title("Cake week").merchant(store)
                .offerType(Offer.OfferType.PERCENTAGE).discountPercent(BigDecimal.TEN)
                .appliedToItems(List.of(cake)).appliedToCategories(List.of(empty)).build());

        assertEquals("\"Cake\" is in the offer \"Cake week\". Take it out of the offer first.",
                assertThrows(BusinessException.class,
                        () -> itemService.deleteItem(store.getId(), cake.getId())).getMessage());
        assertEquals("\"Drinks\" is in the offer \"Cake week\". Take it out of the offer first.",
                assertThrows(BusinessException.class,
                        () -> categoryService.deleteCategory(store.getId(), empty.getId())).getMessage());

        offers.delete(offer);
        itemService.deleteItem(store.getId(), cake.getId());
        categoryService.deleteCategory(store.getId(), empty.getId());
        assertTrue(items.findById(cake.getId()).isEmpty());
        assertTrue(categories.findById(empty.getId()).isEmpty());
    }

    // The app sends an order again because the answer was lost.
    @Test
    void theSameRequestAtTheSameMomentMakesOneOrder() throws Exception {
        String key = UUID.randomUUID().toString();
        AtomicInteger made = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        List<CompletableFuture<Object>> answers = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            answers.add(CompletableFuture.supplyAsync(() -> {
                try {
                    start.await();
                    return orderRequests.once(1L, key, () -> {
                        made.incrementAndGet();
                        return ResponseEntity.ok(Order.builder().id(1L).build());
                    });
                } catch (BusinessException stillInWork) {
                    return stillInWork;
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
            }));
        }
        start.countDown();
        answers.forEach(CompletableFuture::join);
        assertEquals(1, made.get());
    }

    // From the order to the SMS that replaces an undelivered WhatsApp message.
    // Twilio is a fake: it answers inside this program.
    @Test
    void anUndeliveredWhatsAppMessageBecomesOneSms() throws Exception {
        User store = users.save(person(User.Role.MERCHANT).fullName("Tony & Sons \u0641\u0631\u0646")
                .storeLatitude(33.8938).storeLongitude(35.5018).build());
        List<MultiValueMap<String, String>> sent = new CopyOnWriteArrayList<>();
        ClientHttpRequestFactory real = restTemplate.getRequestFactory();
        MockRestServiceServer.bindTo(restTemplate).build()
                .expect(ExpectedCount.manyTimes(), requestTo(containsString("api.twilio.com")))
                .andRespond(request -> {
                    sent.add(UriComponentsBuilder.fromUriString("?"
                            + ((MockClientHttpRequest) request).getBodyAsString()).build().getQueryParams());
                    return withSuccess("{\"sid\":\"SM-real-" + sent.size() + "\"}",
                            MediaType.APPLICATION_JSON).createResponse(request);
                });
        try {
            Order order = orderService.createO2OOrder(store.getId(), "+96170123123", "Near the bank",
                    new BigDecimal("10.00"), null, null, null, 33.8950, 35.5030);
            List<MessageLog> logs = sentMessages(order.getId(), 1);
            assertEquals("WHATSAPP", logs.get(0).getChannel());
            assertEquals("HXplaced", decoded(sent.get(0), "ContentSid"));
            assertTrue(decoded(sent.get(0), "ContentVariables")
                    .contains("\"1\":\"Tony & Sons \u0641\u0631\u0646\""), sent.toString());

            for (int twice = 0; twice < 2; twice++) {
                assertEquals(200, twilioReports("SM-real-1", "undelivered"));
            }
            logs = sentMessages(order.getId(), 2);
            Thread.sleep(500);
            assertEquals(2, sent.size());
            assertEquals("+96170123123", decoded(sent.get(1), "To"));
            assertTrue(decoded(sent.get(1), "Body").contains(order.getTrackingCode() + "?k="));
            assertEquals(List.of("SMS", "WHATSAPP"), logs.stream().map(MessageLog::getChannel).toList());
            assertEquals(MessageLog.DeliveryStatus.FAILED, logs.get(1).getStatus());
        } finally {
            restTemplate.setRequestFactory(real);
        }
    }

    private static String decoded(MultiValueMap<String, String> form, String name) {
        return URLDecoder.decode(form.getFirst(name), StandardCharsets.UTF_8);
    }

    // Messages are sent by another thread. Newest first.
    private List<MessageLog> sentMessages(Long order, int count) throws Exception {
        List<MessageLog> logs = List.of();
        for (int i = 0; i < 100; i++) {
            logs = messageLogs.findByRelatedOrderIdOrderByCreatedAtDesc(order);
            if (logs.size() == count && logs.get(0).getProviderMessageId() != null) {
                return logs;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("expected " + count + " sent messages, got " + logs.size());
    }

    private int twilioReports(String sid, String status) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA1");
        mac.init(new SecretKeySpec("only-for-tests".getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
        String signature = Base64.getEncoder().encodeToString(mac.doFinal(
                ("https://faster.test/api/webhooks/twilio/statusMessageSid" + sid + "MessageStatus" + status)
                        .getBytes(StandardCharsets.UTF_8)));
        return twilioWebhook.handleStatus(Map.of("MessageSid", sid, "MessageStatus", status), signature)
                .getStatusCode().value();
    }

    private Long newDriver() {
        return users.save(person(User.Role.DRIVER)
                .verificationStatus(User.DriverVerificationStatus.APPROVED).build()).getId();
    }

    private static User.UserBuilder person(User.Role role) {
        long unique = System.nanoTime();
        return User.builder().fullName("Test").phone("+961" + unique)
                .email(unique + "@test.invalid").password("x").role(role);
    }

    // Runs all of them together; one that is refused just stops.
    private static void atTheSameMoment(List<Runnable> actions) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        List<Thread> threads = actions.stream().map(action -> new Thread(() -> {
            try {
                start.await();
                action.run();
            } catch (BusinessException refused) {
                // expected for the slower one
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        })).toList();
        threads.forEach(Thread::start);
        start.countDown();
        for (Thread thread : threads) {
            thread.join(20_000);
        }
    }
}
