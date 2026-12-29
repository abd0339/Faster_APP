package com.faster.backend.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import com.faster.backend.entity.LedgerEntry;
import com.faster.backend.entity.LedgerEntry.EntryCategory;
import com.faster.backend.entity.LedgerEntry.EntryType;
import com.faster.backend.entity.Order;
import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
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
    private final User driver = User.builder()
            .id(5L).fullName("Driver").role(User.Role.DRIVER).build();

    @BeforeEach
    void setUp() {
        PricingService pricing = new PricingService(null, null, null, null, null, null, null);
        ReflectionTestUtils.setField(pricing, "merchantCommissionRate", new BigDecimal("0.10"));
        ledgerService = new LedgerService(ledgerRepository, userRepository,
                messagingTemplate, pricing, orderRepository, org.mockito.Mockito.mock(LocationService.class));
        lenient().when(userRepository.findByIdForUpdate(7L)).thenReturn(Optional.of(merchant));
        lenient().when(userRepository.findByIdForUpdate(5L)).thenReturn(Optional.of(driver));
        lenient().when(ledgerRepository.save(any(LedgerEntry.class)))
                .thenAnswer(inv -> inv.getArgument(0));
    }

    private Order order(String total) {
        return Order.builder().id(1L).trackingCode("FST-TEST")
                .merchant(merchant).driver(driver).totalPrice(new BigDecimal(total)).build();
    }

    @Test
    void chargesTenPercentAndMarksTheOrdersAsBilled() {
        List<Order> orders = List.of(order("400.00"), order("600.00"));
        when(orderRepository.findUnbilledDeliveries(7L, BusinessDay.endOf(DAY))).thenReturn(orders);
        when(ledgerRepository.getLatestBalance(7L)).thenReturn(new BigDecimal("25.00"));

        LedgerEntry entry = ledgerService.recordMerchantDailyCommission(merchant, DAY);

        assertEquals(new BigDecimal("100.00"), entry.getAmount());
        assertEquals(new BigDecimal("125.00"), entry.getBalanceAfter());
        assertEquals("Daily commission 10% of $1000.00 sales on 2026-12-06",
                entry.getDescription());
        assertTrue(orders.stream().allMatch(Order::getMerchantCommissionBilled));
    }

    @Test
    void recordsNothingWithoutUnbilledOrders() {
        when(orderRepository.findUnbilledDeliveries(7L, BusinessDay.endOf(DAY)))
                .thenReturn(List.of());

        assertNull(ledgerService.recordMerchantDailyCommission(merchant, DAY));
        verify(ledgerRepository, never()).save(any());
    }

    @Test
    void cancellingABilledOrderRefundsDriverAndMerchant() {
        Order order = order("50.00");
        order.setMerchantCommissionBilled(true);
        driver.setDebtAmount(new BigDecimal("0.10"));
        when(ledgerRepository.findFirstByOrderIdAndCategory(1L, EntryCategory.DRIVER_COMMISSION))
                .thenReturn(Optional.of(LedgerEntry.builder().amount(new BigDecimal("0.60")).build()));
        when(ledgerRepository.getLatestBalance(7L)).thenReturn(new BigDecimal("12.00"));

        ledgerService.refundCommissions(order);

        ArgumentCaptor<LedgerEntry> saved = ArgumentCaptor.forClass(LedgerEntry.class);
        verify(ledgerRepository, times(2)).save(saved.capture());
        assertTrue(saved.getAllValues().stream().allMatch(e ->
                e.getType() == EntryType.CREDIT && e.getCategory() == EntryCategory.REFUND));
        // Already settled most of it: the difference becomes a credit.
        assertEquals(new BigDecimal("-0.50"), driver.getDebtAmount());
        assertEquals(new BigDecimal("5.00"), saved.getAllValues().get(1).getAmount());
        assertEquals(new BigDecimal("7.00"), saved.getAllValues().get(1).getBalanceAfter());
        assertFalse(order.getMerchantCommissionBilled());
    }

    @Test
    void cancellingAnOrderThatWasNeverChargedRefundsNothing() {
        when(ledgerRepository.findFirstByOrderIdAndCategory(1L, EntryCategory.DRIVER_COMMISSION))
                .thenReturn(Optional.empty());

        ledgerService.refundCommissions(order("50.00"));
        verify(ledgerRepository, never()).save(any());
    }

    @Test
    void aRefundGivesBackExactlyWhatTheOrderWasCharged() {
        List<Order> orders = List.of(order("3.35"), order("3.35"), order("3.35"));
        when(orderRepository.findUnbilledDeliveries(7L, BusinessDay.endOf(DAY))).thenReturn(orders);

        LedgerEntry charged = ledgerService.recordMerchantDailyCommission(merchant, DAY);

        // Rounded per order (0.335 -> 0.34), not once for the day's $10.05.
        assertEquals(new BigDecimal("1.02"), charged.getAmount());
        when(ledgerRepository.getLatestBalance(7L)).thenReturn(charged.getAmount());
        ledgerService.refundCommissions(orders.get(0));
        ArgumentCaptor<LedgerEntry> refund = ArgumentCaptor.forClass(LedgerEntry.class);
        verify(ledgerRepository, times(2)).save(refund.capture());
        assertEquals(new BigDecimal("0.34"), refund.getValue().getAmount());
    }

    @Test
    void aStorePaysAtMostWhatItOwes() {
        when(ledgerRepository.getLatestBalance(7L)).thenReturn(new BigDecimal("12.00"));

        assertThrows(BusinessException.class, () -> ledgerService.settleMerchantCommission(
                7L, new BigDecimal("12.01"), "ref", 1L));
        assertEquals(new BigDecimal("0.00"), ledgerService.settleMerchantCommission(
                7L, new BigDecimal("12.00"), "ref", 1L).getBalanceAfter());
    }

    // Anyone's number was accepted as a store.
    @Test
    void onlyAStorePaysStoreCommission() {
        assertThrows(BusinessException.class, () -> ledgerService.settleMerchantCommission(
                5L, BigDecimal.ONE, "ref", 1L));
        verifyNoInteractions(ledgerRepository);
    }

    @Test
    void aDeactivatedStoreIsStillBilled() {
        User closed = User.builder().id(7L).role(User.Role.MERCHANT).isActive(false).build();
        when(userRepository.findByRole(User.Role.MERCHANT)).thenReturn(List.of(closed));
        LedgerService billing = mock(LedgerService.class);
        ReflectionTestUtils.setField(ledgerService, "self", billing);

        ledgerService.recordDailyMerchantCommissions();

        verify(billing).recordMerchantDailyCommission(eq(closed), any());
    }
}
