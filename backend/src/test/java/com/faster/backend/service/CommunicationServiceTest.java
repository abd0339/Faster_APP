package com.faster.backend.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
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
import com.faster.backend.repository.MessageLogRepository;
import com.faster.backend.repository.UserRepository;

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
}
