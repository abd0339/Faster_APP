package com.faster.backend.service;

import com.faster.backend.dto.StoreScheduleRequest;
import com.faster.backend.entity.StoreSchedule;
import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.exception.NotFoundException;
import com.faster.backend.repository.StoreScheduleRepository;
import com.faster.backend.repository.UserRepository;
import com.faster.backend.util.BusinessDay;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class StoreScheduleService {

    private final StoreScheduleRepository scheduleRepository;
    private final UserRepository userRepository;

    // ─── Set schedule for one day ─────────────────────
    @Transactional
    public StoreSchedule setSchedule(
            Long merchantId,
            StoreSchedule.DayOfWeek day,
            LocalTime openTime,
            LocalTime closeTime,
            Boolean isClosed) {

        boolean closed = Boolean.TRUE.equals(isClosed);
        if (day == null) {
            throw new BusinessException("Day of the week is required");
        }
        // An open day without hours used to be saved, and then crashed the
        // store list for every customer when it was read.
        if (!closed && (openTime == null || closeTime == null)) {
            throw new BusinessException("Opening and closing times are required for an open day");
        }
        if (!closed && openTime.equals(closeTime)) {
            throw new BusinessException("Opening and closing times cannot be the same");
        }

        User merchant = userRepository.findById(merchantId)
                .orElseThrow(() -> new NotFoundException(
                    "Merchant not found"));

        // Update if exists, create if not
        StoreSchedule schedule = scheduleRepository
                .findByMerchantIdAndDayOfWeek(
                    merchantId, day)
                .orElse(StoreSchedule.builder()
                    .merchant(merchant)
                    .dayOfWeek(day)
                    .build());

        schedule.setOpenTime(openTime);
        schedule.setCloseTime(closeTime);
        schedule.setIsClosed(
            isClosed != null ? isClosed : false);

        return scheduleRepository.save(schedule);
    }

    // ─── Set several days at once ─────────────────────
    // One transaction: if one day is refused, none of them changes.
    @Transactional
    public void setWeek(Long merchantId, List<StoreScheduleRequest> days) {
        if (days.size() > 7 || days.stream().anyMatch(Objects::isNull)) {
            throw new BusinessException("Send each day of the week once");
        }
        for (StoreScheduleRequest day : days) {
            if (day.getDayOfWeek() == null) continue;
            setSchedule(merchantId, day.getDayOfWeek(), day.getOpenTime(),
                    day.getCloseTime(), day.getIsClosed());
        }
    }

    // ─── Get full weekly schedule ─────────────────────
    public List<StoreSchedule> getSchedule(
            Long merchantId) {
        return scheduleRepository
            .findByMerchantIdOrderByDayOfWeekAsc(
                merchantId);
    }

    // ─── Is the store open RIGHT NOW? ─────────────────
    //
    // FIX (review 2026-11-01): this used to only check today's
    // schedule against [openTime, closeTime] on the same calendar
    // day, which is wrong for any schedule crossing midnight (e.g.
    // open 18:00 / close 02:00 — common for Lebanese restaurants and
    // night venues). At 01:00 the store should read "open" (last
    // night's hours haven't ended yet), but 01:00 isBefore 18:00, so
    // the old check always said "closed" for the entire post-midnight
    // window. setSchedule() never rejected closeTime < openTime
    // either, so this bad-looking-but-intentional state was easy to
    // create and nothing downstream corrected for it.
    //
    // Fix: a schedule where closeTime is before openTime describes an
    // overnight window that continues into the NEXT calendar day, so
    // "open now" has to check two schedule rows: today's (covering
    // the evening-to-midnight portion) and yesterday's (covering any
    // midnight-to-closeTime portion still running from last night).
    public boolean isStoreOpenNow(Long merchantId) {
        return Boolean.TRUE.equals(
                isStoreOpenNowBatch(List.of(merchantId)).get(merchantId));
    }

    // Same check as isStoreOpenNow, batched across several merchants in
    // one query instead of one (or, per merchant, two) round trips each
    // — used by PublicMenuController.getAllMerchants() so a store-browse
    // listing with N merchants doesn't run 2N schedule queries.
    public Map<Long, Boolean> isStoreOpenNowBatch(List<Long> merchantIds) {
        Map<Long, Boolean> result = new HashMap<>();
        if (merchantIds.isEmpty()) {
            return result;
        }
        Map<Long, List<StoreSchedule>> weeks = scheduleRepository
                .findByMerchantIdIn(merchantIds).stream()
                .collect(Collectors.groupingBy(s -> s.getMerchant().getId()));
        for (Long id : merchantIds) {
            result.put(id, isOpen(weeks.getOrDefault(id, List.of()), ZonedDateTime.now(BusinessDay.ZONE)));
        }
        return result;
    }

    // ─── What to tell a customer of a closed store ────
    // Empty while it is open.
    public Optional<String> closedMessage(Long merchantId) {
        return closedMessage(getSchedule(merchantId), ZonedDateTime.now(BusinessDay.ZONE));
    }

    static Optional<String> closedMessage(List<StoreSchedule> week, ZonedDateTime now) {
        if (isOpen(week, now)) {
            return Optional.empty();
        }
        for (int days = 0; days <= 7; days++) {
            StoreSchedule.DayOfWeek day = toScheduleDay(now.getDayOfWeek().plus(days));
            for (StoreSchedule s : week) {
                if (s.getDayOfWeek() != day || Boolean.TRUE.equals(s.getIsClosed())
                        || s.getOpenTime() == null || s.getCloseTime() == null
                        || (days == 0 && !now.toLocalTime().isBefore(s.getOpenTime()))) {
                    continue;
                }
                String when = days == 0 ? "" : days == 1 ? "tomorrow "
                        : "on " + now.getDayOfWeek().plus(days)
                                .getDisplayName(TextStyle.FULL, Locale.ENGLISH) + " ";
                return Optional.of("This store is closed. It opens " + when + "at "
                        + s.getOpenTime().format(DateTimeFormatter.ofPattern("HH:mm")) + ".");
            }
        }
        return Optional.of("This store is closed.");
    }

    /** "Open until 23:00", or when a closed store opens. */
    public static String openingText(List<StoreSchedule> week, ZonedDateTime now) {
        return closedMessage(week, now).orElseGet(() -> {
            StoreSchedule.DayOfWeek today = toScheduleDay(now.getDayOfWeek());
            StoreSchedule.DayOfWeek yesterday = toScheduleDay(now.getDayOfWeek().minus(1));
            // The hours of last night first: they may still run.
            return week.stream()
                    .filter(s -> !Boolean.TRUE.equals(s.getIsClosed()))
                    .filter(s -> s.getDayOfWeek() == today && isOpenAt(s, now.toLocalTime(), true)
                            || s.getDayOfWeek() == yesterday && isOpenAt(s, now.toLocalTime(), false))
                    .min(java.util.Comparator.comparing(s -> s.getDayOfWeek() == today))
                    .map(s -> "Open until " + s.getCloseTime()
                            .format(DateTimeFormatter.ofPattern("HH:mm")))
                    .orElse("Open");
        });
    }

    // A store that never set its hours counts as open: it has always been
    // getting orders.
    private static boolean isOpen(List<StoreSchedule> week, ZonedDateTime now) {
        StoreSchedule.DayOfWeek today = toScheduleDay(now.getDayOfWeek());
        StoreSchedule.DayOfWeek yesterday = toScheduleDay(now.getDayOfWeek().minus(1));
        return week.isEmpty() || week.stream()
                .filter(s -> !Boolean.TRUE.equals(s.getIsClosed()))
                .anyMatch(s -> s.getDayOfWeek() == today && isOpenAt(s, now.toLocalTime(), true)
                        || s.getDayOfWeek() == yesterday && isOpenAt(s, now.toLocalTime(), false));
    }

    // isToday=true: checking a schedule against ITS OWN day — the
    // normal case is nowTime within [open, close]; a midnight-crossing
    // schedule (close < open) is instead open from openTime onward
    // (the portion that continues past midnight into tomorrow).
    //
    // isToday=false: checking YESTERDAY's schedule for overnight
    // continuation — only relevant if it crosses midnight, in which
    // case it's still open until closeTime this morning.
    private static boolean isOpenAt(StoreSchedule s, LocalTime nowTime, boolean isToday) {
        // Rows saved before hours were required may have none: treat as closed.
        if (s.getOpenTime() == null || s.getCloseTime() == null) {
            return false;
        }
        boolean crossesMidnight = s.getCloseTime().isBefore(s.getOpenTime());

        if (isToday) {
            if (!crossesMidnight) {
                return !nowTime.isBefore(s.getOpenTime())
                        && !nowTime.isAfter(s.getCloseTime());
            }
            return !nowTime.isBefore(s.getOpenTime());
        } else {
            return crossesMidnight && !nowTime.isAfter(s.getCloseTime());
        }
    }

    private static StoreSchedule.DayOfWeek toScheduleDay(DayOfWeek javaDow) {
        return StoreSchedule.DayOfWeek.valueOf(javaDow.name());
    }
}
