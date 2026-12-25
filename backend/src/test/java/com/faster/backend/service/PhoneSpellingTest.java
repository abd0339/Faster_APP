package com.faster.backend.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.faster.backend.config.DispatchProperties;
import com.faster.backend.controller.MerchantCustomerController;
import com.faster.backend.dto.LoginRequest;
import com.faster.backend.dto.RegisterRequest;
import com.faster.backend.entity.Order;
import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.exception.NotFoundException;
import com.faster.backend.repository.OrderRepository;
import com.faster.backend.repository.OtpVerificationRepository;
import com.faster.backend.repository.UserRepository;
import com.faster.backend.security.JwtUtil;
import com.faster.backend.security.LiveSessions;

/** The same phone, however it is written, at every place a number comes in. */
@ExtendWith(MockitoExtension.class)
class PhoneSpellingTest {

    private static final String PHONE = "+96171234567";

    @Mock private UserRepository userRepository;
    @Mock private OtpVerificationRepository otpRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private JwtUtil jwtUtil;
    @Mock private CommunicationService communicationService;
    @Mock private OtpRateLimitService otpRateLimitService;
    @Mock private EmailService emailService;
    @Mock private EmailVerificationService emailVerificationService;
    @Mock private LiveSessions liveSessions;
    @Mock private LoginThrottleService loginThrottle;
    @Mock private OrderRepository orderRepository;
    @Mock
    private StoreScheduleService storeSchedules;
    @Mock private LocationService locationService;
    @Mock private SimpMessagingTemplate messagingTemplate;
    @Mock private LedgerService ledgerService;
    @Mock private PricingService pricingService;
    @Mock private PushNotificationService pushNotificationService;
    @Mock private DispatchService dispatchService;
    @Mock private MessageLimitService messageLimits;

    private AuthService auth;
    private OrderService orders;
    private final User user = User.builder().id(7L).phone(PHONE).email("s@example.test")
            .password("hash").fullName("Sami").role(User.Role.CUSTOMER).isActive(true)
            .isBlocked(false).isPhoneVerified(true).build();

    @BeforeEach
    void setUp() {
        auth = new AuthService(userRepository, otpRepository, passwordEncoder, jwtUtil,
                communicationService, otpRateLimitService, emailService,
                emailVerificationService, liveSessions, loginThrottle);
        orders = new OrderService(orderRepository, userRepository, locationService,
                messagingTemplate, ledgerService, communicationService, pricingService,
                pushNotificationService, dispatchService, new DispatchProperties(), messageLimits, storeSchedules);
        lenient().when(passwordEncoder.matches(any(), any())).thenReturn(true);
        lenient().when(userRepository.save(any())).thenAnswer(i -> i.getArgument(0));
        lenient().when(orderRepository.save(any())).thenAnswer(i -> i.getArgument(0));
        lenient().when(userRepository.findById(1L)).thenReturn(Optional.of(User.builder().id(1L).build()));
        BigDecimal fee = new BigDecimal("1.50");
        lenient().when(pricingService.calculateDeliveryFee(any(), any(), any(), any())).thenReturn(fee);
        lenient().when(pricingService.calculateRideFee(any(), any(), any(), any(), any())).thenReturn(fee);
        lenient().when(pricingService.calculateDriverCommission(any())).thenReturn(BigDecimal.ONE);
    }

    private RegisterRequest registration(String phone) {
        RegisterRequest r = new RegisterRequest();
        r.setFullName("Sami");
        r.setPhone(phone);
        r.setEmail("new@example.test");
        r.setPassword("Password-1");
        r.setRole("CUSTOMER");
        return r;
    }

    private LoginRequest login(String phone) {
        LoginRequest r = new LoginRequest();
        r.setPhone(phone);
        r.setPassword("Password-1");
        return r;
    }

    @ParameterizedTest
    @ValueSource(strings = { PHONE, "96171234567", "+961071234567", "071234567" })
    void isOneAccount(String spelling) {
        auth.register(registration(spelling));
        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(saved.capture());
        assertThat(saved.getValue().getPhone()).isEqualTo(PHONE);

        lenient().when(userRepository.findByPhone(PHONE)).thenReturn(Optional.of(user));
        assertThatThrownBy(() -> auth.register(registration(spelling)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("already registered");
        assertThat(auth.login(login(spelling)).getFullName()).isEqualTo("Sami");
        Map<?, ?> found = (Map<?, ?>) new MerchantCustomerController(userRepository)
                .lookupCustomer(spelling).getBody();
        assertThat(found.get("found")).isEqualTo(true);
    }

    @ParameterizedTest
    @ValueSource(strings = { PHONE, "96171234567", "+961071234567", "071234567" })
    void isOneRecipient(String spelling) {
        Order parcel = orders.createDirectDeliveryOrder(1L, BigDecimal.TEN, 33.9, 35.5, "a",
                33.8, 35.5, "b", spelling, null);
        Order phoneOrder = orders.createO2OOrder(1L, spelling, "b", BigDecimal.TEN,
                33.9, 35.5, "a", null, null);
        Order ride = orders.createMobilityOrder(1L, null, 33.9, 35.5, "a",
                33.8, 35.5, "b", spelling, null);
        assertThat(parcel.getOfflineCustomerPhone()).isEqualTo(PHONE);
        assertThat(phoneOrder.getOfflineCustomerPhone()).isEqualTo(PHONE);
        assertThat(ride.getOfflineCustomerPhone()).isEqualTo(PHONE);
    }

    @Test
    void anOrderForSomethingElseIsRefused() {
        for (String phone : new String[] { "abc", "12", "+961961705553", null }) {
            assertThatThrownBy(() -> orders.createDirectDeliveryOrder(1L, BigDecimal.TEN,
                    33.9, 35.5, "a", 33.8, 35.5, "b", phone, null))
                    .isInstanceOf(BusinessException.class).hasMessageContaining("phone number");
        }
        verify(orderRepository, never()).save(any());
    }

    // The daily limit of codes counted each spelling on its own.
    @Test
    void unknownNumbersShareOneCodeLimit() {
        auth.sendPasswordResetCode("071234567");
        verify(otpRateLimitService).checkAndRecord(eq(PHONE), any());
    }

    @Test
    void anOldAccountIsFoundByItsOldSpelling() {
        lenient().when(userRepository.findByPhone("71234567")).thenReturn(Optional.of(user));
        assertThat(auth.login(login("71234567")).getFullName()).isEqualTo("Sami");
        assertThatThrownBy(() -> auth.login(login("70000000"))).isInstanceOf(NotFoundException.class);
        verify(userRepository, never()).findByEmail(anyString());
    }
}
