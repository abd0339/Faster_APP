package com.faster.backend.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import com.faster.backend.entity.LedgerEntry;
import com.faster.backend.entity.User;
import com.faster.backend.repository.LedgerRepository;
import com.faster.backend.repository.OrderRepository;
import com.faster.backend.repository.UserRepository;
import com.faster.backend.util.BusinessDay;

@ExtendWith(MockitoExtension.class)
class LedgerServiceMerchantCommissionTest {

    @Mock
    private LedgerRepository ledgerRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private SimpMessagingTemplate messagingTemplate;
    @Mock
    private OrderRepository orderRepository;

    private LedgerService ledgerService;

    private static final LocalDate DAY = LocalDate.parse("2026-12-06");
    private final User merchant = User.builder()
            .id(7L).fullName("Store").role(User.Role.MERCHANT).build();

    @BeforeEach
    void setUp() {
        PricingService pricing = new PricingService(null, null, null, null, null);
        ReflectionTestUtils.setField(pricing, "merchantCommissionRate", new BigDecimal("0.10"));
        ledgerService = new LedgerService(ledgerRepository, userRepository,
                messagingTemplate, pricing, orderRepository);
    }

    private void salesOfDay(String amount) {
        when(orderRepository.getMerchantDailySales(
                7L, BusinessDay.startOf(DAY), BusinessDay.endOf(DAY)))
                .thenReturn(new BigDecimal(amount));
    }

    @Test
    void chargesTenPercentOfTheDaysSales() {
        salesOfDay("1000.00");
        when(userRepository.findByIdForUpdate(7L)).thenReturn(Optional.of(merchant));
        when(ledgerRepository.getLatestBalance(7L)).thenReturn(new BigDecimal("25.00"));
        when(ledgerRepository.save(any(LedgerEntry.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        LedgerEntry entry = ledgerService.recordMerchantDailyCommission(merchant, DAY);

        assertEquals(new BigDecimal("100.00"), entry.getAmount());
        assertEquals(new BigDecimal("125.00"), entry.getBalanceAfter());
        assertEquals("Daily commission 10% of $1000.00 sales on 2026-12-06",
                entry.getDescription());
    }

    @Test
    void recordsNothingForADayWithoutSales() {
        salesOfDay("0");

        assertNull(ledgerService.recordMerchantDailyCommission(merchant, DAY));
        verify(ledgerRepository, never()).save(any());
    }
}
