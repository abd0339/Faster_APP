package com.faster.backend.repository;

import com.faster.backend.entity.Order;
import com.faster.backend.entity.RideVehicle;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface OrderRepository
        extends JpaRepository<Order, Long> {

    // ─── Find order by id, with driver eagerly fetched ───
    // FIX: Order.driver is a lazy @ManyToOne that IS serialized
    // (unlike merchant/customer, which are @JsonIgnore'd), and
    // spring.jpa.open-in-view=false means the Hibernate session
    // backing a plain findById() is long closed by the time Jackson
    // tries to serialize the response -- any order with a driver
    // assigned threw LazyInitializationException on the live app
    // (confirmed: GET /api/orders/{id}, PATCH .../status with
    // DISPUTED, and every list endpoint below). Call sites that
    // return the Order entity itself must use this instead of the
    // plain findById.
    @Query("SELECT o FROM Order o LEFT JOIN FETCH o.driver " +
           "LEFT JOIN FETCH o.merchant " +
           "LEFT JOIN FETCH o.customer " +
           "WHERE o.id = :id")
    Optional<Order> findByIdWithDriver(@Param("id") Long id);

    // ─── Every order, newest first (admin) ────────────
    @Query("SELECT o FROM Order o LEFT JOIN FETCH o.driver " +
           "LEFT JOIN FETCH o.merchant " +
           "WHERE o.id < :before ORDER BY o.id DESC")
    List<Order> findAllWithDriver(@Param("before") long before, Pageable page);

    long countByDriverIdAndStatus(Long driverId, Order.OrderStatus status);

    // ─── Until the end of the transaction nobody changes it ─
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("SELECT o FROM Order o WHERE o.id = :id")
    Optional<Order> findByIdForShare(@Param("id") Long id);

    // ─── Does this user appear on any order? ──────────
    @Query("SELECT COUNT(o) > 0 FROM Order o " +
           "WHERE o.customer.id = :userId OR o.driver.id = :userId " +
           "OR o.merchant.id = :userId")
    boolean existsForUser(@Param("userId") Long userId);

    @Query("SELECT COUNT(o) > 0 FROM Order o " +
           "WHERE (o.customer.id = :userId OR o.driver.id = :userId " +
           "OR o.merchant.id = :userId) " +
           "AND o.status NOT IN ('DELIVERED', 'CANCELLED')")
    boolean existsUnfinishedForUser(@Param("userId") Long userId);

    @Query("SELECT COUNT(o) FROM Order o WHERE o.customer.id = :customerId " +
           "AND o.status NOT IN ('DELIVERED', 'CANCELLED', 'DISPUTED')")
    long countOpenByCustomer(@Param("customerId") Long customerId);

    // ─── Forget a deleted user's number ───────────────
    // Kept on unfinished orders: that delivery still needs it.
    @Modifying
    @Query("UPDATE Order o SET o.offlineCustomerPhone = null " +
           "WHERE o.offlineCustomerPhone = :phone " +
           "AND o.status IN ('DELIVERED', 'CANCELLED')")
    void eraseContactPhone(@Param("phone") String phone);

    // ─── Vehicle a ride was priced for ────────────────
    // A projection on purpose: loading the entity before assignDriver's
    // bulk update would leave a stale copy in the session.
    @Query("SELECT o.rideVehicle FROM Order o WHERE o.id = :id")
    Optional<RideVehicle> findRideVehicleById(@Param("id") Long id);

    // ─── Find order by tracking code ─────────────────
    // Used for O2O tracking link (public endpoint) -- same
    // LazyInitializationException risk as findByIdWithDriver above.
    @Query("SELECT o FROM Order o LEFT JOIN FETCH o.driver " +
           "WHERE o.trackingCode = :trackingCode")
    Optional<Order> findByTrackingCode(
            @Param("trackingCode") String trackingCode);

    // ─── All orders for a merchant ────────────────────
    @Query("SELECT o FROM Order o LEFT JOIN FETCH o.driver " +
           "WHERE o.merchant.id = :merchantId " +
           "AND o.hiddenByMerchant = false " +
           "AND o.id < :before ORDER BY o.id DESC")
    List<Order> findOfMerchant(@Param("merchantId") Long merchantId,
            @Param("before") long before, Pageable page);

    // ─── Active orders for a merchant ─────────────────
    @Query("SELECT o FROM Order o LEFT JOIN FETCH o.driver " +
           "WHERE o.merchant.id = :merchantId " +
           "AND o.status NOT IN " +
           "('DELIVERED', 'CANCELLED', 'DISPUTED') " +
           "ORDER BY o.createdAt DESC")
    List<Order> findActiveOrdersByMerchant(
            @Param("merchantId") Long merchantId);

    // ─── All orders for a driver ──────────────────────
    @Query("SELECT o FROM Order o LEFT JOIN FETCH o.driver " +
           "LEFT JOIN FETCH o.merchant " +
           "LEFT JOIN FETCH o.customer " +
           "WHERE o.driver.id = :driverId " +
           "AND o.id < :before ORDER BY o.id DESC")
    List<Order> findOfDriver(@Param("driverId") Long driverId,
            @Param("before") long before, Pageable page);

    // ─── Totals of a driver or a store ────────────────
    // One row per status: status, number of orders, delivery fees.
    @Query("SELECT o.status, COUNT(o), COALESCE(SUM(o.deliveryFee), 0) FROM Order o " +
           "WHERE o.driver.id = :userId OR o.merchant.id = :userId " +
           "GROUP BY o.status")
    List<Object[]> totalsByStatus(@Param("userId") Long userId);

    // ─── Active orders for a driver ───────────────────
    @Query("SELECT o FROM Order o LEFT JOIN FETCH o.driver " +
           "LEFT JOIN FETCH o.merchant " +
           "LEFT JOIN FETCH o.customer " +
           "WHERE o.driver.id = :driverId " +
           "AND o.status NOT IN " +
           "('DELIVERED', 'CANCELLED', 'DISPUTED')")
    List<Order> findActiveOrdersByDriver(
            @Param("driverId") Long driverId);

    // ─── All orders for a customer ────────────────────
    @Query("SELECT o FROM Order o LEFT JOIN FETCH o.driver " +
           "LEFT JOIN FETCH o.merchant " +
           "WHERE o.customer.id = :customerId " +
           "AND o.hiddenByCustomer = false " +
           "AND o.id < :before ORDER BY o.id DESC")
    List<Order> findOfCustomer(@Param("customerId") Long customerId,
            @Param("before") long before, Pageable page);

    // ─── Find by single status ordered ────────────────
    @Query("SELECT o FROM Order o LEFT JOIN FETCH o.driver " +
           "LEFT JOIN FETCH o.merchant " +
           "WHERE o.status = :status " +
           "ORDER BY o.createdAt DESC")
    List<Order> findByStatusOrderByCreatedAtDesc(
            @Param("status") Order.OrderStatus status);

    // ─── Find by multiple statuses ordered ────────────
    // Used by AdminService.getActiveOrders() to return all
    // in-progress orders: PENDING + ACCEPTED + PREPARING
    //                   + READY_FOR_PICKUP + PICKED_UP
    @Query("SELECT o FROM Order o LEFT JOIN FETCH o.driver " +
           "LEFT JOIN FETCH o.merchant " +
           "WHERE o.status IN :statuses " +
           "ORDER BY o.createdAt DESC")
    List<Order> findByStatusInOrderByCreatedAtDesc(
            @Param("statuses") List<Order.OrderStatus> statuses);

    // ─── O2O orders with a suspiciously low manual price ─
    // (M3 fix) — review queue, not a block. See PricingService
    // .validateO2OPrice() and OrderService.createO2OOrder().
    @Query("SELECT o FROM Order o LEFT JOIN FETCH o.driver " +
           "WHERE o.isPriceFlagged = true " +
           "ORDER BY o.createdAt DESC")
    List<Order> findByIsPriceFlaggedTrueOrderByCreatedAtDesc(Pageable page);

    // ─── Orders with a flagged delivery distance ─────────
    // (input-hardening) — review queue, not a block. See
    // PricingService.exceedsMaxDeliveryDistance().
    @Query("SELECT o FROM Order o LEFT JOIN FETCH o.driver " +
           "WHERE o.isDistanceFlagged = true " +
           "ORDER BY o.createdAt DESC")
    List<Order> findByIsDistanceFlaggedTrueOrderByCreatedAtDesc(Pageable page);

    // ─── Find pending orders for a merchant ───────────
    @Query("SELECT o FROM Order o " +
           "WHERE o.status = 'PENDING' " +
           "AND o.merchant.id = :merchantId " +
           "ORDER BY o.createdAt ASC")
    List<Order> findPendingOrdersByMerchant(
            @Param("merchantId") Long merchantId);

    // ─── Does this driver already have a job? ─────────
    // Called while the driver's row is locked, so two accepts by the same
    // driver cannot both see "no job".
    @Query("SELECT COUNT(o) > 0 FROM Order o " +
           "WHERE o.driver.id = :driverId " +
           "AND o.status NOT IN ('DELIVERED', 'CANCELLED', 'DISPUTED')")
    boolean driverHasActiveOrder(@Param("driverId") Long driverId);

    // ─── Take a cancelled order off someone's list ────
    @Modifying
    @Query("UPDATE Order o SET o.hiddenByCustomer = true " +
           "WHERE o.id = :orderId AND o.customer.id = :userId " +
           "AND o.status = 'CANCELLED'")
    int hideForCustomer(@Param("orderId") Long orderId,
                        @Param("userId") Long userId);

    @Modifying
    @Query("UPDATE Order o SET o.hiddenByMerchant = true " +
           "WHERE o.id = :orderId AND o.merchant.id = :userId " +
           "AND o.status = 'CANCELLED'")
    int hideForMerchant(@Param("orderId") Long orderId,
                        @Param("userId") Long userId);

    // ─── Move an order to its next status (atomic) ────
    // Only succeeds if the order is still in the status the caller
    // validated the transition from, so a concurrent accept, cancel or
    // dispute is never overwritten.
    @Modifying
    @Query("UPDATE Order o SET o.status = :next, " +
           "o.updatedAt = :now " +
           "WHERE o.id = :orderId " +
           "AND o.status = :expected")
    int transitionStatus(
            @Param("orderId") Long orderId,
            @Param("expected") Order.OrderStatus expected,
            @Param("next") Order.OrderStatus next,
            @Param("now") LocalDateTime now);

    // ─── Assign driver to order (atomic) ─────────────
    // Only succeeds if order is still PENDING
    // Prevents two drivers accepting the same order
    @Modifying
    @Query("UPDATE Order o SET o.driver.id = :driverId, " +
           "o.status = 'ACCEPTED', " +
           "o.acceptedAt = :now, " +
           "o.updatedAt = :now " +
           "WHERE o.id = :orderId " +
           "AND o.status = 'PENDING'")
    int assignDriver(
            @Param("orderId") Long orderId,
            @Param("driverId") Long driverId,
            @Param("now") LocalDateTime now);

    // ─── Cancel order (atomic) ────────────────────────
    // Only succeeds if order is still PENDING — same atomicity
    // guarantee as assignDriver, in the other direction. A plain
    // findById -> in-Java status check -> save() here would race
    // assignDriver: if a driver's accept commits between this
    // transaction's read and its save(), the stale entity's save
    // would silently overwrite the just-committed ACCEPTED status
    // (and driver_id) back to CANCELLED/null.
    @Modifying
    @Query("UPDATE Order o SET o.status = 'CANCELLED', " +
           "o.updatedAt = :now " +
           "WHERE o.id = :orderId " +
           "AND o.status = 'PENDING' AND o.storeStartedAt IS NULL")
    int cancelIfPending(
            @Param("orderId") Long orderId,
            @Param("now") LocalDateTime now);

    // ─── A driver leaves the order (atomic) ───────────
    // Back to the search, as long as it has not been collected.
    @Modifying
    @Query("UPDATE Order o SET o.driver = null, " +
           "o.status = 'PENDING', " +
           "o.acceptedAt = null, " +
           "o.noDriverAlertAt = null, " +
           "o.updatedAt = :now " +
           "WHERE o.id = :orderId AND o.driver.id = :driverId " +
           "AND o.status IN ('ACCEPTED', 'PREPARING', 'READY_FOR_PICKUP')")
    int releaseToSearch(
            @Param("orderId") Long orderId,
            @Param("driverId") Long driverId,
            @Param("now") LocalDateTime now);

    // ─── Orders that nobody takes ─────────────────────
    // A waiting order changes when it is made, when a driver leaves it and
    // when its place is corrected: from then on somebody waits for it.
    @Query("SELECT o.id FROM Order o WHERE o.status = 'PENDING' " +
           "AND o.storeStartedAt IS NULL AND o.updatedAt < :before ORDER BY o.id")
    List<Long> findUntaken(@Param("before") LocalDateTime before);

    // The store has made it, so it is not simply closed.
    @Query("SELECT o.id FROM Order o WHERE o.status = 'PENDING' " +
           "AND o.storeStartedAt IS NOT NULL AND o.updatedAt < :before ORDER BY o.id")
    List<Long> findPreparedUntaken(@Param("before") LocalDateTime before);

    @Modifying
    @Query("UPDATE Order o SET o.noDriverAlertAt = :now " +
           "WHERE o.id = :orderId AND o.status = 'PENDING' " +
           "AND o.updatedAt < :before AND o.noDriverAlertAt IS NULL")
    int noteNoDriverAlert(
            @Param("orderId") Long orderId,
            @Param("before") LocalDateTime before,
            @Param("now") LocalDateTime now);

    @Modifying
    @Query("UPDATE Order o SET o.status = 'CANCELLED', " +
           "o.cancelReason = :reason, " +
           "o.updatedAt = :now " +
           "WHERE o.id = :orderId " +
           "AND o.status = 'PENDING' AND o.updatedAt < :before")
    int closeIfUntaken(
            @Param("orderId") Long orderId,
            @Param("reason") String reason,
            @Param("before") LocalDateTime before,
            @Param("now") LocalDateTime now);

    // ─── Dispute order (atomic) ───────────────────────
    // Same atomicity guarantee as assignDriver/cancelIfPending —
    // disputeOrder's own pre-checks only reject an ALREADY
    // CANCELLED/DISPUTED order from a stale read; this WHERE clause
    // is what actually prevents disputing an order that a concurrent
    // accept/cancel/status-update just changed underneath it.
    @Modifying
    @Query("UPDATE Order o SET o.status = 'DISPUTED', " +
           "o.disputeReason = :reason, " +
           "o.updatedAt = :now " +
           "WHERE o.id = :orderId " +
           "AND o.status NOT IN ('PENDING', 'CANCELLED', 'DISPUTED')")
    int disputeIfNotTerminal(
            @Param("orderId") Long orderId,
            @Param("reason") String reason,
            @Param("now") LocalDateTime now);

    // ─── Resolve a dispute (atomic) ───────────────────
    // Only succeeds if the order is still DISPUTED. Used by
    // OrderService.resolveDispute (admin action) so a dispute can
    // only be resolved once, same shape as the other 3 guarded
    // writes above.
    @Modifying
    @Query("UPDATE Order o SET o.status = :resolution, " +
           "o.updatedAt = :now " +
           "WHERE o.id = :orderId " +
           "AND o.status = 'DISPUTED'")
    int resolveIfDisputed(
            @Param("orderId") Long orderId,
            @Param("resolution") Order.OrderStatus resolution,
            @Param("now") LocalDateTime now);

    // ─── Count orders by status for merchant ──────────
    @Query("SELECT COUNT(o) FROM Order o " +
           "WHERE o.merchant.id = :merchantId " +
           "AND o.status = :status")
    long countByMerchantAndStatus(
            @Param("merchantId") Long merchantId,
            @Param("status") Order.OrderStatus status);

    // ─── Driver earnings query ────────────────────────
    @Query("SELECT SUM(o.commissionAmount) FROM Order o " +
           "WHERE o.driver.id = :driverId " +
           "AND o.status = 'DELIVERED' " +
           "AND o.deliveredAt >= :from")
    BigDecimal sumDriverCommission(
            @Param("driverId") Long driverId,
            @Param("from") LocalDateTime from);

    // ─── Count by status ──────────────────────────────
    long countByStatus(Order.OrderStatus status);

    // ─── Count across several statuses in one round trip ─
    long countByStatusIn(List<Order.OrderStatus> statuses);

    // ─── Count orders created in a time range ─────────
    @Query("SELECT COUNT(o) FROM Order o " +
           "WHERE o.createdAt >= :from AND o.createdAt < :to")
    long countCreatedInRange(
            @Param("from") LocalDateTime from,
            @Param("to") LocalDateTime to);

    // ─── Count delivered orders in a time range ───────
    @Query("SELECT COUNT(o) FROM Order o " +
           "WHERE o.status = 'DELIVERED' " +
           "AND o.deliveredAt >= :from AND o.deliveredAt < :to")
    long countDeliveredInRange(
            @Param("from") LocalDateTime from,
            @Param("to") LocalDateTime to);

    // ─── Deliveries the merchant still owes commission on ─
    // Not limited to one day: an order that was disputed, or a night the
    // job did not run, is picked up the next time.
    @Query("SELECT o FROM Order o " +
           "WHERE o.merchant.id = :merchantId " +
           "AND o.status = 'DELIVERED' " +
           "AND o.deliveredAt < :before " +
           "AND (o.merchantCommissionBilled IS NULL " +
           "     OR o.merchantCommissionBilled = false)")
    List<Order> findUnbilledDeliveries(
            @Param("merchantId") Long merchantId,
            @Param("before") LocalDateTime before);

        /** Orders waiting for a driver since a moment between the two times.
         * With their store, whose name the offer shows. */
        @EntityGraph(attributePaths = "merchant")
        List<Order> findByStatusAndDriverIsNullAndUpdatedAtBetweenOrderByCreatedAtAsc(
                        Order.OrderStatus status, LocalDateTime from, LocalDateTime to);

        /** Asks the database, not the copy already loaded in this transaction. */
        boolean existsByIdAndStatusAndDriverIsNull(Long id, Order.OrderStatus status);

    // ─── Delivered, and the store has no stars for it yet ─
    @Query("SELECT o FROM Order o WHERE o.merchant.id = :merchantId " +
           "AND o.customer.id = :customerId AND o.status = 'DELIVERED' " +
           "AND NOT EXISTS (SELECT f.id FROM OrderFeedback f " +
           "     WHERE f.orderId = o.id AND f.merchantStars IS NOT NULL) " +
           "ORDER BY o.id DESC")
    List<Order> findToReview(@Param("merchantId") Long merchantId,
            @Param("customerId") Long customerId, Pageable page);
}
