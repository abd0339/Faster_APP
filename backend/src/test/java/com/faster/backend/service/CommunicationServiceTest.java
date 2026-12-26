package com.faster.backend.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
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
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestTemplate;

import com.faster.backend.entity.Order;
import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.repository.MessageLogRepository;
import com.faster.backend.repository.UserRepository;
import com.faster.backend.util.SmsText;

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
    private CommunicationService service;

    @BeforeEach
    void setUp() {
        service = new CommunicationService(messageLogRepository, restTemplate,
                userRepository, pushNotificationService, links, messageLimits);
        lenient().when(messageLimits.allowOrderMessage()).thenReturn(true);
        ReflectionTestUtils.setField(service, "twilioAccountSid", "test");
        ReflectionTestUtils.setField(service, "twilioAuthToken", "test");
        lenient().when(messageLogRepository.save(any())).thenAnswer(i -> i.getArgument(0));
        lenient().when(userRepository.findByPhone(anyString())).thenReturn(Optional.empty());
        lenient().when(restTemplate.exchange(anyString(), eq(HttpMethod.POST), any(), eq(Map.class)))
                .thenReturn(ResponseEntity.ok(Map.of("sid", "SM1")));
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
