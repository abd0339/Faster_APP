package com.faster.backend.repository;

import com.faster.backend.entity.StoreSchedule;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface StoreScheduleRepository
        extends JpaRepository<StoreSchedule, Long> {

    // ─── Full weekly schedule for a merchant ─────────
    List<StoreSchedule> findByMerchantIdOrderByDayOfWeekAsc(
            Long merchantId);

    // ─── Schedule for a specific day ─────────────────
    Optional<StoreSchedule> findByMerchantIdAndDayOfWeek(
            Long merchantId,
            StoreSchedule.DayOfWeek dayOfWeek);

    // ─── Weeks of several merchants in one round trip ─
    List<StoreSchedule> findByMerchantIdIn(List<Long> merchantIds);
}
