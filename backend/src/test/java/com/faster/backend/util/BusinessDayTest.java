package com.faster.backend.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

class BusinessDayTest {

    @Test
    void winterDayStartsTwoHoursBeforeUtcMidnight() {
        assertEquals(LocalDateTime.parse("2026-12-05T22:00"),
                BusinessDay.startOf(LocalDate.parse("2026-12-06"), ZoneOffset.UTC));
    }

    @Test
    void summerDayStartsThreeHoursBeforeUtcMidnight() {
        assertEquals(LocalDateTime.parse("2026-06-30T21:00"),
                BusinessDay.startOf(LocalDate.parse("2026-07-01"), ZoneOffset.UTC));
    }

    @Test
    void isUnshiftedWhenTimestampsAreAlreadyStoredInBeirutTime() {
        assertEquals(LocalDateTime.parse("2026-12-06T00:00"),
                BusinessDay.startOf(LocalDate.parse("2026-12-06"), ZoneId.of("Asia/Beirut")));
    }

    @Test
    void consecutiveDaysLeaveNoGap() {
        LocalDate day = LocalDate.parse("2026-12-06");
        assertEquals(BusinessDay.startOf(day.plusDays(1)), BusinessDay.endOf(day));
    }
}
