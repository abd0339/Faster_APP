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

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.faster.backend.dto.StoreScheduleRequest;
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
        when(scheduleRepository.findByMerchantIdIn(anyList())).thenReturn(List.of(broken));
        broken.setDayOfWeek(StoreSchedule.DayOfWeek.valueOf(
                java.time.ZonedDateTime.now(java.time.ZoneId.of("Asia/Beirut")).getDayOfWeek().name()));

        Map<Long, Boolean> open = service.isStoreOpenNowBatch(List.of(1L));

        assertEquals(1, open.size());
        assertFalse(open.get(1L));
    }

    // ─── Opening hours when ordering ──────────────────

    private static StoreSchedule hours(StoreSchedule.DayOfWeek day, String open, String close) {
        return StoreSchedule.builder().dayOfWeek(day).isClosed(open == null)
                .openTime(open == null ? null : LocalTime.parse(open))
                .closeTime(close == null ? null : LocalTime.parse(close)).build();
    }

    // 2026-12-21 is a Monday.
    private static ZonedDateTime at(String dateTime) {
        return LocalDateTime.parse(dateTime).atZone(ZoneId.of("Asia/Beirut"));
    }

    private static String told(List<StoreSchedule> week, String dateTime) {
        return StoreScheduleService.closedMessage(week, at(dateTime)).orElse("open");
    }

    @Test
    void saysWhenAClosedStoreOpens() {
        List<StoreSchedule> week = List.of(
                hours(StoreSchedule.DayOfWeek.MONDAY, "09:00", "22:00"),
                hours(StoreSchedule.DayOfWeek.TUESDAY, "10:30", "22:00"),
                hours(StoreSchedule.DayOfWeek.WEDNESDAY, null, null),
                hours(StoreSchedule.DayOfWeek.FRIDAY, "12:00", "22:00"));

        assertEquals("open", told(week, "2026-12-21T09:00"));
        assertEquals("This store is closed. It opens at 09:00.", told(week, "2026-12-21T08:59"));
        assertEquals("This store is closed. It opens tomorrow at 10:30.", told(week, "2026-12-21T22:01"));
        assertEquals("This store is closed. It opens on Friday at 12:00.", told(week, "2026-12-23T12:00"));
        assertEquals("This store is closed. It opens on Monday at 09:00.", told(week, "2026-12-25T23:00"));
    }

    @Test
    void hoursOverMidnightStayOpen() {
        List<StoreSchedule> week = List.of(hours(StoreSchedule.DayOfWeek.MONDAY, "18:00", "02:00"));

        assertEquals("open", told(week, "2026-12-21T23:30"));
        assertEquals("open", told(week, "2026-12-22T01:59"));
        assertEquals("This store is closed. It opens on Monday at 18:00.", told(week, "2026-12-22T02:01"));
        assertEquals("This store is closed. It opens at 18:00.", told(week, "2026-12-21T01:00"));
    }

    // Such stores always got orders; refusing them now would stop them silently.
    @Test
    void aStoreThatNeverSetItsHoursIsOpen() {
        assertEquals("open", told(List.of(), "2026-12-21T03:00"));
        when(scheduleRepository.findByMerchantIdIn(anyList())).thenReturn(List.of());
        assertTrue(service.isStoreOpenNow(1L));
    }

    @Test
    void aStoreThatIsAlwaysClosedSaysOnlyThat() {
        assertEquals("This store is closed.",
                told(List.of(hours(StoreSchedule.DayOfWeek.MONDAY, null, null)), "2026-12-21T12:00"));
    }

    @Test
    void aWeekHasSevenDays() {
        assertThrows(BusinessException.class,
                () -> service.setWeek(1L, Collections.nCopies(8, new StoreScheduleRequest())));
        assertThrows(BusinessException.class,
                () -> service.setWeek(1L, Collections.singletonList(null)));
        verify(scheduleRepository, never()).save(any());
    }
}
