package com.faster.backend.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.repository.UserRepository;

@ExtendWith(MockitoExtension.class)
class MessageLimitServiceTest {

    @Mock
    private RedisDailyCounterService counter;
    @Mock
    private UserRepository userRepository;
    @Mock
    private EmailService emailService;

    private MessageLimitService limits;

    @BeforeEach
    void setUp() {
        limits = new MessageLimitService(counter,
                new AdminAlerts(userRepository, emailService), 2, 5, 3, 4);
    }

    private User user(long id, User.Role role) {
        return User.builder().id(id).role(role).email("a@example.test").build();
    }

    @Test
    void aCustomerIsStoppedAfterTheDailyLimitAndAStoreLater() {
        when(counter.incrementWithDailyWindow(anyString())).thenReturn(2L, 3L, 5L);
        User customer = user(1, User.Role.CUSTOMER);

        assertThatCode(() -> limits.checkSender(customer)).doesNotThrowAnyException();
        assertThatThrownBy(() -> limits.checkSender(customer))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("2");
        assertThatCode(() -> limits.checkSender(user(2, User.Role.MERCHANT)))
                .doesNotThrowAnyException();
    }

    @Test
    void theSystemStopsAtItsDailyLimitAndTellsTheAdminOnce() {
        when(userRepository.findByRole(User.Role.ADMIN))
                .thenReturn(List.of(user(9, User.Role.ADMIN)));
        when(counter.incrementWithDailyWindow(anyString())).thenReturn(3L, 4L, 5L);

        assertThat(limits.allowOrderMessage()).isTrue();
        assertThat(limits.allowOrderMessage()).isFalse();
        assertThat(limits.allowOrderMessage()).isFalse();
        verify(emailService, times(1)).sendAdminAlert(eq("a@example.test"), anyString(), anyString());
    }

    @Test
    void codesHaveTheirOwnLimit() {
        when(counter.incrementWithDailyWindow(anyString())).thenReturn(4L, 9L);
        assertThat(limits.allowCode()).isTrue();
        assertThat(limits.allowCode()).isFalse();
        verify(counter, never()).incrementWithDailyWindow("messages:day:orders");
    }

    // An unknown count must not mean unlimited paid messages.
    @Test
    void nothingPaidIsSentWhileTheCounterIsDown() {
        when(counter.incrementWithDailyWindow(anyString()))
                .thenThrow(new IllegalStateException("redis down"));
        assertThat(limits.allowOrderMessage()).isFalse();
        assertThatThrownBy(() -> limits.checkSender(user(1, User.Role.CUSTOMER)))
                .isInstanceOf(BusinessException.class);
        verify(emailService, never()).sendAdminAlert(any(), any(), any());
    }
}
