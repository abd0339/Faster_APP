package com.faster.backend.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.faster.backend.entity.StoreSchedule;
import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.repository.StoreScheduleRepository;
import com.faster.backend.repository.UserRepository;

@ExtendWith(MockitoExtension.class)
class StoreScheduleServiceTest {

    @Mock private StoreScheduleRepository scheduleRepository;
    @Mock private UserRepository userRepository;
    @InjectMocks private StoreScheduleService service;

    @Test
    void anOpenDayWithoutHoursIsRefused() {
        assertThrows(BusinessException.class, () -> service.setSchedule(
                1L, StoreSchedule.DayOfWeek.MONDAY, null, LocalTime.of(22, 0), false));
        assertThrows(BusinessException.class, () -> service.setSchedule(
                1L, StoreSchedule.DayOfWeek.MONDAY, LocalTime.of(9, 0), null, null));
        assertThrows(BusinessException.class, () -> service.setSchedule(
                1L, StoreSchedule.DayOfWeek.MONDAY, LocalTime.of(9, 0), LocalTime.of(9, 0), false));
        assertThrows(BusinessException.class, () -> service.setSchedule(
                1L, null, LocalTime.of(9, 0), LocalTime.of(22, 0), false));
        verify(scheduleRepository, never()).save(any());
    }

    @Test
    void aClosedDayNeedsNoHours() {
        User merchant = User.builder().id(1L).build();
        when(userRepository.findById(1L)).thenReturn(Optional.of(merchant));
        when(scheduleRepository.findByMerchantIdAndDayOfWeek(1L, StoreSchedule.DayOfWeek.SUNDAY))
                .thenReturn(Optional.empty());
        when(scheduleRepository.save(any())).thenAnswer(i -> i.getArgument(0));

        StoreSchedule saved = service.setSchedule(1L, StoreSchedule.DayOfWeek.SUNDAY, null, null, true);

        assertTrue(saved.getIsClosed());
    }

    @Test
    void anOldRowWithoutHoursCountsAsClosedInsteadOfCrashing() {
        User merchant = User.builder().id(1L).build();
        StoreSchedule broken = StoreSchedule.builder().merchant(merchant).isClosed(false).build();
        lenient().when(scheduleRepository.findOpenSchedules(anyList(), anyList()))
                .thenReturn(List.of(broken));
        broken.setDayOfWeek(StoreSchedule.DayOfWeek.valueOf(
                java.time.ZonedDateTime.now(java.time.ZoneId.of("Asia/Beirut")).getDayOfWeek().name()));

        Map<Long, Boolean> open = service.isStoreOpenNowBatch(List.of(1L));

        assertEquals(1, open.size());
        assertFalse(open.get(1L));
    }
}
