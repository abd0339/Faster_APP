package com.faster.backend.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import com.faster.backend.entity.MessageLog;
import com.faster.backend.entity.Order;
import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.repository.MessageLogRepository;
import com.faster.backend.repository.OrderRepository;
import com.faster.backend.repository.UserRepository;
import com.faster.backend.util.SmsText;

import tools.jackson.databind.ObjectMapper;

/** Checks the texts we pay for. Nothing is sent: Twilio is a mock. */
@ExtendWith(MockitoExtension.class)
class CommunicationServiceTest {

    @Mock
    private MessageLogRepository messageLogRepository;
    @Mock
    private RestTemplate restTemplate;
    @Mock
    private UserRepository userRepository;
    @Mock
    private PushNotificationService pushNotificationService;

    @Mock
    private MessageLimitService messageLimits;

    private final TrackingLinks links =
            new TrackingLinks("test-secret-test-secret-test-secret", "https://example.test");
    @Mock
    private OrderRepository orderRepository;
    private CommunicationService service;

    @BeforeEach
    void setUp() {
        service = service("", "");
        lenient().when(messageLimits.allowOrderMessage()).thenReturn(true);
        lenient().when(messageLogRepository.save(any())).thenAnswer(i -> i.getArgument(0));
        lenient().when(userRepository.findByPhone(anyString())).thenReturn(Optional.empty());
        lenient().when(restTemplate.exchange(anyString(), eq(HttpMethod.POST), any(), eq(Map.class)))
                .thenReturn(ResponseEntity.ok(Map.of("sid", "SM1")));
    }

    private CommunicationService service(String orderPlacedSid, String driverOnWaySid) {
        CommunicationService made = new CommunicationService(messageLogRepository, restTemplate,
                userRepository, pushNotificationService, links, messageLimits,
                new WhatsAppTemplates(links, orderPlacedSid, driverOnWaySid),
                orderRepository, new ObjectMapper());
        ReflectionTestUtils.setField(made, "twilioAccountSid", "test");
        ReflectionTestUtils.setField(made, "twilioAuthToken", "test");
        ReflectionTestUtils.setField(made, "baseUrl", "https://example.test");
        return made;
    }

    private Order parcel() {
        return Order.builder().id(7L).trackingCode("FST-AAAABBBB22")
                .offlineCustomerPhone("+96170000000")
                .deliveryAddress("Hamra, Beirut")
                .grandTotal(new BigDecimal("12.50"))
                .build();
    }

    @SuppressWarnings("unchecked")
    private String sentText() {
        ArgumentCaptor<HttpEntity<MultiValueMap<String, String>>> request =
                ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate).exchange(anyString(), eq(HttpMethod.POST), request.capture(), eq(Map.class));
        return request.getValue().getBody().getFirst("Body");
    }

    // Without the key the recipient could not share a location.
    @Test
    void theRecipientGetsTheLinkWithTheKey() {
        service.sendO2OTrackingLink(parcel());
        assertThat(sentText()).contains(links.urlFor("FST-AAAABBBB22"));
    }

    @Test
    void nothingIsSentOnceTheDailyLimitIsReached() {
        when(messageLimits.allowOrderMessage()).thenReturn(false);
        service.sendO2OTrackingLink(parcel());
        verifyNoInteractions(restTemplate);
    }

    @Test
    void codesAreCountedOnTheirOwn() {
        service.sendOtpMessage("+96170000000", "123456");
        verifyNoInteractions(restTemplate);
        when(messageLimits.allowCode()).thenReturn(true);
        service.sendOtpMessage("+96170000000", "123456");
        assertThat(sentText()).contains("123456");
    }

    private static final String ARABIC = "\u0634\u0627\u0631\u0639 \u0627\u0644\u062D\u0645\u0631\u0627";

    private void cheap(String text) {
        assertThat(SmsText.clean(text)).isEqualTo(text);
        assertThat(SmsText.parts(text)).as(text).isLessThanOrEqualTo(2);
    }

    private User.UserBuilder person(String name) {
        return User.builder().id(9L).fullName(name).phone("+96170000000");
    }

    // One Arabic letter made it five paid parts.
    @Test
    void arabicAndLongTextsStayCheap() {
        for (String text : new String[] { ARABIC, "x".repeat(255), "Caf\u00E9 \uD83C\uDF55 \u2013 Joe\u2019s" }) {
            for (String kind : new String[] { "store", "parcel", "ride" }) {
                clearInvocations(restTemplate);
                Order order = parcel();
                order.setOrderType(kind.equals("ride")
                        ? Order.OrderType.MOBILITY : Order.OrderType.LOGISTICS);
                order.setDeliveryAddress(text);
                order.setOfflineCustomerLandmark(text);
                order.setGrandTotal(new BigDecimal("50000.00"));
                order.setCustomer(person(text).build());
                order.setMerchant(kind.equals("store") ? person(text).build() : null);
                service.sendO2OTrackingLink(order);
                cheap(sentText());
                assertThat(sentText()).endsWith(links.urlFor("FST-AAAABBBB22"));

                clearInvocations(restTemplate);
                order.setDriver(person(text).vehicleType("TOKTOK").vehiclePlate(text).build());
                service.sendDriverAssignedNotification(order);
                cheap(sentText());
                assertThat(sentText()).endsWith(links.urlFor("FST-AAAABBBB22"));
            }
            clearInvocations(restTemplate);
            service.sendDriverDebtNotification(person(text).build(), "120.50");
            cheap(sentText());
        }
    }

    // The recipient waited for something that never came.
    @Test
    void theRecipientHearsThatTheOrderWasCancelled() {
        service.sendOrderCancelledNotification(parcel());
        cheap(sentText());
        assertThat(sentText()).contains("FST-AAAABBBB22").contains("cancelled");

        clearInvocations(restTemplate);
        when(userRepository.findByPhone("+96170000000"))
                .thenReturn(Optional.of(person("Rana").build()));
        when(pushNotificationService.canReach(9L)).thenReturn(true);
        service.sendOrderCancelledNotification(parcel());
        verify(pushNotificationService).sendToUser(eq(9L), anyString(), anyString(), any());
        verifyNoInteractions(restTemplate);
    }

    // A private parcel said "your order from Store", with the time in UTC.
    @Test
    void saysWhatIsComing() {
        Order parcel = parcel();
        parcel.setOrderType(Order.OrderType.LOGISTICS);
        parcel.setCustomer(person("Rana Khalil").build());
        service.sendO2OTrackingLink(parcel);
        assertThat(sentText()).contains("Rana is sending you a parcel").contains("$12.50")
                .doesNotContain("Store").doesNotContain("Khalil");

        clearInvocations(restTemplate);
        parcel.setOrderType(Order.OrderType.MOBILITY);
        service.sendO2OTrackingLink(parcel);
        assertThat(sentText()).contains("Rana booked a ride for you");

        clearInvocations(restTemplate);
        parcel.setOrderType(Order.OrderType.LOGISTICS);
        parcel.setMerchant(person("Falafel Sahyoun").build());
        service.sendO2OTrackingLink(parcel);
        assertThat(sentText()).contains("your order from Falafel Sahyoun");
    }

    @Test
    void aRegisteredPersonWithAPhoneAppGetsAPushInstead() {
        User person = person("Rana").build();
        when(userRepository.findByPhone("+96170000000")).thenReturn(Optional.of(person));
        when(pushNotificationService.canReach(9L)).thenReturn(true);
        Order order = parcel();
        order.setDriver(person("Ali").build());

        service.sendO2OTrackingLink(order);
        service.sendDriverAssignedNotification(order);
        service.sendPlatformAnnouncement("+96170000000", ARABIC);
        service.sendDriverDebtNotification(person, "5.00");

        verify(pushNotificationService, times(4)).sendToUser(eq(9L), anyString(), anyString(), any());
        verifyNoInteractions(restTemplate);
    }

    // Neither a push nor an SMS reached them.
    @Test
    void aRegisteredPersonWithoutTheAppGetsAnSms() {
        when(userRepository.findByPhone("+96170000000")).thenReturn(Optional.of(person("Rana").build()));
        service.sendO2OTrackingLink(parcel());
        assertThat(sentText()).contains("Faster App");
        verify(pushNotificationService, never()).sendToUser(any(), any(), any(), any());
    }

    // ─── WhatsApp templates ─────────────────────────

    private Order storeOrder() {
        Order order = parcel();
        order.setOrderType(Order.OrderType.LOGISTICS);
        order.setMerchant(person("Al Furn\nBakery").build());
        order.setDriver(person("Ali").vehicleType("MOTO").vehiclePlate("").build());
        return order;
    }

    @SuppressWarnings("unchecked")
    private List<MultiValueMap<String, String>> requests(int count) {
        ArgumentCaptor<HttpEntity<MultiValueMap<String, String>>> request =
                ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate, times(count))
                .exchange(anyString(), eq(HttpMethod.POST), request.capture(), eq(Map.class));
        return request.getAllValues().stream().map(HttpEntity::getBody).toList();
    }

    private static Map<?, ?> values(MultiValueMap<String, String> form) {
        return new ObjectMapper().readValue(form.getFirst("ContentVariables"), Map.class);
    }

    private static List<String> channels(List<MessageLog> logs) {
        return logs.stream().map(MessageLog::getChannel).toList();
    }

    private List<MessageLog> savedLogs() {
        ArgumentCaptor<MessageLog> saved = ArgumentCaptor.forClass(MessageLog.class);
        verify(messageLogRepository, atLeastOnce()).save(saved.capture());
        return saved.getAllValues().stream().distinct().toList();
    }

    @Test
    void aStoreOrderUsesBothTemplates() {
        service = service("HXplaced", "HXdriver");
        Order order = storeOrder();

        service.sendO2OTrackingLink(order);
        service.sendDriverAssignedNotification(order);

        var sent = requests(2);
        String end = links.pathEndFor("FST-AAAABBBB22");
        assertThat(sent.get(0).getFirst("To")).isEqualTo("whatsapp:+96170000000");
        assertThat(sent.get(0).getFirst("ContentSid")).isEqualTo("HXplaced");
        assertThat(sent.get(0).getFirst("Body")).isNull();
        assertThat(sent.get(0).getFirst("StatusCallback"))
                .isEqualTo("https://example.test/api/webhooks/twilio/status");
        assertThat(values(sent.get(0))).isEqualTo(Map.of(
                "1", "Al Furn Bakery", "2", "FST-AAAABBBB22", "3", "12.50", "4", end));
        assertThat(sent.get(1).getFirst("ContentSid")).isEqualTo("HXdriver");
        assertThat(values(sent.get(1))).isEqualTo(Map.of(
                "1", "Ali", "2", "FST-AAAABBBB22", "3", "MOTO", "4", "not given", "5", end));
        assertThat(links.urlFor("FST-AAAABBBB22")).endsWith("/tracking/public/" + end);
        // The SMS text stays in the log, for the backup.
        assertThat(savedLogs()).allSatisfy(log -> {
            assertThat(log.getChannel()).isEqualTo("WHATSAPP");
            assertThat(log.getMessageBody()).contains(links.urlFor("FST-AAAABBBB22"));
        });
    }

    // "Your order from ..." is wrong for a parcel, "with order" for a ride.
    @Test
    void parcelsAndRidesGetOnlyWhatFits() {
        service = service("HXplaced", "HXdriver");
        Order parcel = storeOrder();
        parcel.setMerchant(null);

        service.sendO2OTrackingLink(parcel);
        service.sendDriverAssignedNotification(parcel);
        var sent = requests(2);
        assertThat(sent.get(0).getFirst("Body")).contains("parcel");
        assertThat(sent.get(1).getFirst("ContentSid")).isEqualTo("HXdriver");

        clearInvocations(restTemplate);
        parcel.setOrderType(Order.OrderType.MOBILITY);
        service.sendO2OTrackingLink(parcel);
        service.sendDriverAssignedNotification(parcel);
        assertThat(requests(2)).allSatisfy(form -> assertThat(form.getFirst("ContentSid")).isNull());
    }

    @Test
    void withoutTemplateIdsEverythingIsAnSms() {
        service.sendO2OTrackingLink(storeOrder());
        service.sendDriverAssignedNotification(storeOrder());
        assertThat(requests(2)).allSatisfy(form -> {
            assertThat(form.getFirst("To")).isEqualTo("+96170000000");
            assertThat(form.getFirst("ContentSid")).isNull();
        });
    }

    @Test
    void whenTwilioRefusesWhatsAppTheSmsIsSentOnce() {
        service = service("HXplaced", "HXdriver");
        when(restTemplate.exchange(anyString(), eq(HttpMethod.POST), any(), eq(Map.class)))
                .thenThrow(new HttpClientErrorException(HttpStatus.BAD_REQUEST))
                .thenReturn(ResponseEntity.ok(Map.of("sid", "SM2")));

        service.sendO2OTrackingLink(storeOrder());

        var sent = requests(2);
        assertThat(sent.get(1).getFirst("To")).isEqualTo("+96170000000");
        assertThat(sent.get(1).getFirst("Body")).contains(links.urlFor("FST-AAAABBBB22"));
        assertThat(channels(savedLogs())).containsExactly("WHATSAPP", "SMS");
    }

    // The message may be on its way: a second one would be paid and confusing.
    @Test
    void afterATimeoutNoSecondMessageIsSent() {
        service = service("HXplaced", "HXdriver");
        when(restTemplate.exchange(anyString(), eq(HttpMethod.POST), any(), eq(Map.class)))
                .thenThrow(new ResourceAccessException("Read timed out"));

        service.sendO2OTrackingLink(storeOrder());

        requests(1);
    }

    private MessageLog failedWhatsApp() {
        return MessageLog.builder().id(3L).channel("WHATSAPP").recipientPhone("+96170000000")
                .messageType(MessageLog.MessageType.O2O_TRACKING_LINK).relatedOrderId(7L)
                .trackingCode("FST-AAAABBBB22").messageBody("Faster App: your order").build();
    }

    @Test
    void anUndeliveredWhatsAppIsSentAgainAsSms() {
        Order order = storeOrder();
        order.setStatus(Order.OrderStatus.PENDING);
        when(orderRepository.findByIdWithDriver(7L)).thenReturn(Optional.of(order));

        service.sendSmsInstead(failedWhatsApp());

        assertThat(sentText()).isEqualTo("Faster App: your order");
    }

    @Test
    void noLateSmsAboutAnOrderThatIsOver() {
        Order order = storeOrder();
        order.setStatus(Order.OrderStatus.CANCELLED);
        when(orderRepository.findByIdWithDriver(7L)).thenReturn(Optional.of(order));

        service.sendSmsInstead(failedWhatsApp());

        verifyNoInteractions(restTemplate);
    }

    @Test
    void noLateSmsAboutADriverWhoLeft() {
        Order order = storeOrder();
        order.setStatus(Order.OrderStatus.PENDING);
        order.setDriver(null);
        when(orderRepository.findByIdWithDriver(7L)).thenReturn(Optional.of(order));
        MessageLog failed = failedWhatsApp();
        failed.setMessageType(MessageLog.MessageType.O2O_DRIVER_ASSIGNED);

        service.sendSmsInstead(failed);

        verifyNoInteractions(restTemplate);
    }

    @Test
    void aLateSmsNamesOnlyTheDriverWhoStillBringsIt() {
        service = service("HXplaced", "HXdriver");
        Order order = storeOrder();
        order.setStatus(Order.OrderStatus.ACCEPTED);
        order.setDriver(person("Samir Haddad").vehicleType("MOTO").build());
        when(orderRepository.findByIdWithDriver(7L)).thenReturn(Optional.of(order));
        service.sendDriverAssignedNotification(order);
        MessageLog failed = savedLogs().get(0);

        order.setDriver(person("Omar Said").vehicleType("CAR").vehiclePlate("B 123").build());
        service.sendSmsInstead(failed);
        requests(1); // only the WhatsApp message

        order.setDriver(person("Samir Haddad").vehicleType("MOTO").build());
        service.sendSmsInstead(failed);
        assertThat(requests(2).get(1).getFirst("Body")).contains("Samir Haddad (MOTO)");
    }

    @Test
    void anAnnouncementThatWouldLoseItsWordsIsRefused() {
        assertThatThrownBy(() -> service.checkAnnouncement("+96170000000", ARABIC))
                .isInstanceOf(BusinessException.class).hasMessageContaining("Latin letters");
        assertThatThrownBy(() -> service.checkAnnouncement("+96170000000", "x".repeat(400)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("too long");
        service.checkAnnouncement("+96170000000", "Closed tomorrow \uD83C\uDF89");

        when(userRepository.findByPhone("+96170000000")).thenReturn(Optional.of(person("Rana").build()));
        when(pushNotificationService.canReach(9L)).thenReturn(true);
        service.checkAnnouncement("+96170000000", ARABIC);
    }
}
