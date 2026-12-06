package com.faster.backend.util;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * Calendar days as the business sees them (Beirut), expressed in the zone
 * entity timestamps are stored in. Timestamps are written with
 * LocalDateTime.now(), so they carry the JVM's default zone (UTC in
 * production) and must not be compared with raw Beirut midnights.
 */
public final class BusinessDay {

    public static final ZoneId ZONE = ZoneId.of("Asia/Beirut");

    private BusinessDay() {
    }

    public static LocalDate today() {
        return LocalDate.now(ZONE);
    }

    /** Wall-clock time in Beirut, for comparing with dates merchants typed. */
    public static LocalDateTime now() {
        return LocalDateTime.now(ZONE);
    }

    /** Beirut midnight at the start of {@code day}, in the storage zone. */
    public static LocalDateTime startOf(LocalDate day) {
        return startOf(day, ZoneId.systemDefault());
    }

    /** Exclusive end of {@code day}: the start of the following one. */
    public static LocalDateTime endOf(LocalDate day) {
        return startOf(day.plusDays(1));
    }

    static LocalDateTime startOf(LocalDate day, ZoneId storageZone) {
        return day.atStartOfDay(ZONE)
                .withZoneSameInstant(storageZone)
                .toLocalDateTime();
    }
}
