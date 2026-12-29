package com.faster.backend.repository;

import com.faster.backend.entity.LedgerEntry;
import com.faster.backend.entity.User;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

@Repository
public interface LedgerRepository
        extends JpaRepository<LedgerEntry, Long> {

    // ─── Full ledger, newest first ────────────────────
    // LedgerEntry.order is lazy but serialized, so it must be fetched
    // here: the session is closed by the time the response is written.
    // userId 0 = everybody.
    @Query("SELECT l FROM LedgerEntry l LEFT JOIN FETCH l.order JOIN FETCH l.user u " +
           "WHERE l.id < :before AND u.role IN :roles AND l.category IN :categories " +
           "AND (:userId = 0 OR u.id = :userId) ORDER BY l.id DESC")
    List<LedgerEntry> findForAdmin(@Param("before") long before,
            @Param("roles") Collection<User.Role> roles,
            @Param("categories") Collection<LedgerEntry.EntryCategory> categories,
            @Param("userId") long userId, Pageable page);

    // ─── What each store owes ─────────────────────────
    // The balance of its last entry; stores have no column for it.
    @Query("SELECT l.user.id, l.balanceAfter FROM LedgerEntry l WHERE l.id IN (" +
           "SELECT MAX(x.id) FROM LedgerEntry x WHERE x.user.role = 'MERCHANT' " +
           "GROUP BY x.user.id)")
    List<Object[]> storeBalanceRows();

    default Map<Long, BigDecimal> storeBalances() {
        return byUser(storeBalanceRows());
    }

    // Delivered, and added to the balance in the coming night.
    @Query("SELECT o.merchant.id, COALESCE(SUM(o.merchantCommission), 0) FROM Order o " +
           "WHERE o.merchant IS NOT NULL AND o.status = 'DELIVERED' " +
           "AND COALESCE(o.merchantCommissionBilled, false) = false " +
           "GROUP BY o.merchant.id")
    List<Object[]> storeCommissionNotBilledRows();

    default Map<Long, BigDecimal> storeCommissionNotBilled() {
        return byUser(storeCommissionNotBilledRows());
    }

    private static Map<Long, BigDecimal> byUser(List<Object[]> rows) {
        return rows.stream().collect(Collectors.toMap(
                row -> (Long) row[0], row -> new BigDecimal(row[1].toString())));
    }

    // ─── Payments received since ──────────────────────
    @Query("SELECT COALESCE(SUM(l.amount), 0) FROM LedgerEntry l " +
           "WHERE l.category IN ('DRIVER_SETTLEMENT', 'MERCHANT_SETTLEMENT') " +
           "AND l.createdAt >= :from")
    BigDecimal sumPaymentsSince(@Param("from") LocalDateTime from);

    // ─── All entries for a user ───────────────────────
    List<LedgerEntry> findByUserIdOrderByCreatedAtDesc(
            Long userId, Pageable page);

    // ─── Entries by category ──────────────────────────
    List<LedgerEntry> findByUserIdAndCategoryOrderByCreatedAtDesc(
            Long userId,
            LedgerEntry.EntryCategory category);

    // ─── Entries by type (DEBIT/CREDIT) ──────────────
    List<LedgerEntry> findByUserIdAndTypeOrderByCreatedAtDesc(
            Long userId,
            LedgerEntry.EntryType type);

    // ─── Get latest balance for a user ───────────────
    // Uses Pageable instead of LIMIT (LIMIT is not standard JPQL)
    // Returns the most recent balanceAfter value
    @Query("SELECT l.balanceAfter FROM LedgerEntry l " +
           "WHERE l.user.id = :userId " +
           "ORDER BY l.createdAt DESC")
    List<BigDecimal> findLatestBalancePage(
            @Param("userId") Long userId,
            Pageable pageable);

    // ─── Convenience default method ───────────────────
    // Call this everywhere instead of findLatestBalancePage directly
    default BigDecimal getLatestBalance(Long userId) {
        List<BigDecimal> results = findLatestBalancePage(
                userId, PageRequest.of(0, 1));
        return results.isEmpty() ? null : results.get(0);
    }

    // ─── Total driver commission (sum of all DEBIT entries) ──
    @Query("SELECT COALESCE(SUM(l.amount), 0) " +
           "FROM LedgerEntry l " +
           "WHERE l.user.id = :driverId " +
           "AND l.category = 'DRIVER_COMMISSION' " +
           "AND l.type = 'DEBIT'")
    BigDecimal sumDriverTotalCommission(
            @Param("driverId") Long driverId);

    // ─── Driver entries in date range ─────────────────
    @Query("SELECT l FROM LedgerEntry l " +
           "WHERE l.user.id = :userId " +
           "AND l.createdAt BETWEEN :from AND :to " +
           "ORDER BY l.createdAt DESC")
    List<LedgerEntry> findByUserIdAndDateRange(
            @Param("userId") Long userId,
            @Param("from") LocalDateTime from,
            @Param("to") LocalDateTime to);

    // ─── Merchant monthly commission total ────────────
    @Query("SELECT COALESCE(SUM(o.merchantCommission), 0) " +
           "FROM Order o " +
           "WHERE o.merchant.id = :merchantId " +
           "AND o.status = 'DELIVERED' " +
           "AND o.deliveredAt >= :startOfMonth " +
           "AND o.deliveredAt < :endOfMonth")
    BigDecimal getMerchantMonthlyCommission(
            @Param("merchantId") Long merchantId,
            @Param("startOfMonth") LocalDateTime startOfMonth,
            @Param("endOfMonth") LocalDateTime endOfMonth);

    // ─── Platform total revenue (all commissions ever) ──
    @Query("SELECT COALESCE(SUM(CASE WHEN l.category = 'REFUND' " +
           "THEN -l.amount ELSE l.amount END), 0) " +
           "FROM LedgerEntry l " +
           "WHERE l.category IN " +
           "('DRIVER_COMMISSION', 'MERCHANT_COMMISSION', 'REFUND')")
    BigDecimal getPlatformTotalRevenue();

    // ─── Platform revenue in date range ───────────────
    @Query("SELECT COALESCE(SUM(CASE WHEN l.category = 'REFUND' " +
           "THEN -l.amount ELSE l.amount END), 0) " +
           "FROM LedgerEntry l " +
           "WHERE l.category IN " +
           "('DRIVER_COMMISSION', 'MERCHANT_COMMISSION', 'REFUND') " +
           "AND l.createdAt >= :from AND l.createdAt < :to")
    BigDecimal getPlatformRevenueInRange(
            @Param("from") LocalDateTime from,
            @Param("to") LocalDateTime to);

    // ─── All driver commission entries (admin view) ───
    @Query("SELECT l FROM LedgerEntry l LEFT JOIN FETCH l.order " +
           "WHERE l.category = 'DRIVER_COMMISSION' " +
           "ORDER BY l.createdAt DESC")
    List<LedgerEntry> findAllDriverCommissions();

    // ─── Unsettled commissions for one driver ─────────
    @Query("SELECT l FROM LedgerEntry l " +
           "WHERE l.user.id = :driverId " +
           "AND l.category = 'DRIVER_COMMISSION' " +
           "AND l.type = 'DEBIT' " +
           "ORDER BY l.createdAt DESC")
    List<LedgerEntry> findUnsettledCommissions(
            @Param("driverId") Long driverId);

    boolean existsByUserId(Long userId);

    // ─── The entry of one kind for an order ───────────
    Optional<LedgerEntry> findFirstByOrderIdAndCategory(
            Long orderId,
            LedgerEntry.EntryCategory category);

    // ─── Check if order already has a ledger entry ────
    // Used in recordDriverCommission() to prevent double-recording
    boolean existsByOrderIdAndCategory(
            Long orderId,
            LedgerEntry.EntryCategory category);
}
