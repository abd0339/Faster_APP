package com.faster.backend.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.faster.backend.entity.Order.OrderStatus;
import com.faster.backend.repository.UserRepository;
import com.faster.backend.service.OrderService;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Who sees which phone number, name and address of an order. */
class OrderJsonTest {

    private static final String CUSTOMER_PHONE = "+96170111111";
    private static final String DRIVER_PHONE = "+96170222222";
    private static final String RECEIVER_PHONE = "+96170333333";

    private final UserRepository users = mock(UserRepository.class);
    private final OrderService service = new OrderService(
            null, users, null, null, null, null, null, null, null, null, null, null);

    private static Order.OrderBuilder order(OrderStatus status) {
        return Order.builder().id(9L).status(status).totalPrice(BigDecimal.TEN)
                .merchant(User.builder().id(3L).fullName("Al Jem3a").build())
                .driver(User.builder().id(5L).fullName("Samir Khoury").phone(DRIVER_PHONE)
                        .email("samir@test.invalid").password("secret").debtAmount(BigDecimal.ONE).build())
                .customer(User.builder().id(1L).fullName("Rana Haddad").phone(CUSTOMER_PHONE).build())
                .pickupAddress("Store street").pickupLat(33.8).pickupLng(35.5)
                .deliveryAddress("Hamra, building 4").deliveryLat(33.9).deliveryLng(35.4)
                .customerNotes("Third floor").exchangeRate(new BigDecimal("89500.00"));
    }

    private static JsonNode json(Order order) {
        return JsonMapper.builder().build().valueToTree(order);
    }

    @Test
    void theCustomerCanCallTheDriverOnlyWhileTheOrderIsOnItsWay() {
        for (OrderStatus status : OrderStatus.values()) {
            JsonNode driver = json(order(status).build()).get("driver");
            boolean carried = switch (status) {
                case ACCEPTED, PREPARING, READY_FOR_PICKUP, PICKED_UP -> true;
                default -> false;
            };
            assertThat(driver.get("fullName").asString()).isEqualTo("Samir Khoury");
            assertThat(driver.get("phone").isNull()).as(status.name()).isNotEqualTo(carried);
            assertThat(driver.toString()).doesNotContain("samir@test.invalid", "secret", "debt");
        }
        assertThat(json(order(OrderStatus.ACCEPTED).build()).get("exchangeRate").decimalValue())
                .isEqualByComparingTo("89500");
    }

    @Test
    void theDriverSeesTheNumberOnlyWhenTheCustomerSharesIt() {
        JsonNode shared = json(service.forDriver(order(OrderStatus.PICKED_UP).phoneShared(true).build()));
        assertThat(shared.get("customerPhone").asString()).isEqualTo(CUSTOMER_PHONE);

        JsonNode hidden = json(service.forDriver(order(OrderStatus.PICKED_UP).phoneShared(false).build()));
        assertThat(hidden.get("customerName").asString()).isEqualTo("Rana");
        assertThat(hidden.toString()).doesNotContain(CUSTOMER_PHONE, "Haddad");
        assertThat(hidden.get("deliveryAddress").asString()).isEqualTo("Hamra, building 4");
    }

    // They have no app, so there is no chat.
    @Test
    void theNumberOfAReceiverStaysVisible() {
        JsonNode parcel = json(service.forDriver(order(OrderStatus.PICKED_UP).phoneShared(false)
                .merchant(null).offlineCustomerPhone(RECEIVER_PHONE).build()));
        assertThat(parcel.get("offlineCustomerPhone").asString()).isEqualTo(RECEIVER_PHONE);
        assertThat(parcel.toString()).doesNotContain(CUSTOMER_PHONE);
    }

    @ParameterizedTest
    @EnumSource(names = { "DELIVERED", "CANCELLED", "DISPUTED" })
    void afterTheEndTheDriverSeesNothingOfTheCustomer(OrderStatus status) {
        JsonNode store = json(service.forDriver(order(status).phoneShared(true)
                .offlineCustomerPhone(RECEIVER_PHONE).offlineCustomerLandmark("Near the bank").build()));
        assertThat(store.toString()).doesNotContain(CUSTOMER_PHONE, RECEIVER_PHONE, "Rana",
                "Hamra", "33.9", "35.4", "Third floor", "Near the bank");
        assertThat(store.get("pickupAddress").asString()).isEqualTo("Store street");
        assertThat(store.get("storeName").asString()).isEqualTo("Al Jem3a");

        // Where a ride began can be the passenger's home.
        JsonNode ride = json(service.forDriver(order(status).merchant(null).build()));
        assertThat(ride.toString()).doesNotContain("Store street", "33.8", "35.5");
    }

    @Test
    void thePersonAPhoneOrderIsForIsItsCustomer() {
        Order phoneOrder = order(OrderStatus.ACCEPTED).customer(null)
                .offlineCustomerPhone(RECEIVER_PHONE).build();
        User receiver = User.builder().id(8L).fullName("Omar Said").phone("70 333 333").build();
        User stranger = User.builder().id(7L).phone(CUSTOMER_PHONE).build();
        assertThat(phoneOrder.isFor(receiver)).isTrue();
        assertThat(phoneOrder.isFor(stranger)).isFalse();
        // Of a parcel only the sender is: the receiver has their own page.
        assertThat(order(OrderStatus.ACCEPTED).offlineCustomerPhone(RECEIVER_PHONE).build()
                .isFor(receiver)).isFalse();

        assertThat(service.forDriver(phoneOrder).getCustomerName()).isNull();
        when(users.findByPhone(RECEIVER_PHONE)).thenReturn(Optional.of(receiver));
        assertThat(service.forDriver(phoneOrder).getCustomerName()).isEqualTo("Omar");
    }
}
