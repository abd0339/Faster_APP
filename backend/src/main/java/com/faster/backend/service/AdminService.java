package com.faster.backend.service;

import com.faster.backend.dto.AdminStatsResponse;
import com.faster.backend.dto.AdminUserResponse;
import com.faster.backend.dto.LedgerSummary;
import com.faster.backend.entity.DriverDocumentType;
import com.faster.backend.entity.LedgerEntry;
import com.faster.backend.entity.Order;
import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.exception.NotFoundException;
import com.faster.backend.repository.LedgerRepository;
import com.faster.backend.repository.OrderRepository;
import com.faster.backend.repository.UserRepository;
import com.faster.backend.security.LiveSessions;
import com.faster.backend.util.AfterCommit;
import com.faster.backend.util.BusinessDay;
import com.faster.backend.util.Paging;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class AdminService {

    private final UserRepository userRepository;
    private final OrderRepository orderRepository;
    private final LedgerRepository ledgerRepository;
    private final LedgerService ledgerService;
    private final OrderService orderService;
    private final SimpMessagingTemplate messagingTemplate;
    private final DriverService driverService;
    private final FileStorageService fileStorageService;
    private final LiveSessions liveSessions;
    private final CommunicationService communicationService;

    // Nobody else might be left to let them in again.
    private static void requireSomebodyElse(Long userId, Long adminId) {
        if (userId.equals(adminId)) {
            throw new BusinessException("You cannot do this with your own account.");
        }
    }

    // ─────────────────────────────────────────────────
    // PLATFORM STATS — Full dashboard overview
    // ─────────────────────────────────────────────────
    public AdminStatsResponse getPlatformStats() {

        // FIX: the comment here used to claim "Asia/Beirut handled by
        // app timezone", but nothing in the repo actually sets the
        // JVM's default zone (confirmed UTC) — an unzoned LocalDate.now()
        // silently used UTC's calendar day, undercounting "today" for
        // the first ~2 hours after Beirut midnight. Same bug and fix as
        // LedgerService's scheduled jobs.
        LocalDate today = BusinessDay.today();
        LocalDateTime startOfDay = BusinessDay.startOf(today);
        LocalDateTime endOfDay = BusinessDay.endOf(today);

        // ─── User counts ──────────────────────────────
        long totalUsers    = userRepository.count();
        long totalMerchants = userRepository.countByRole(User.Role.MERCHANT);
        long totalDrivers  = userRepository.countByRole(User.Role.DRIVER);
        long totalCustomers = userRepository.countByRole(User.Role.CUSTOMER);
        long blockedDrivers = userRepository.countByIsBlockedTrue();
        long activeDrivers  = userRepository.countByIsOnlineTrue();

        // ─── Order counts ─────────────────────────────
        long totalOrders   = orderRepository.count();
        long pendingOrders = orderRepository.countByStatus(
                Order.OrderStatus.PENDING);

        // Active = all in-progress statuses
        // (not just PENDING — that is waiting for driver)
        long activeOrders = orderRepository.countByStatusIn(List.of(
                Order.OrderStatus.ACCEPTED,
                Order.OrderStatus.PREPARING,
                Order.OrderStatus.READY_FOR_PICKUP,
                Order.OrderStatus.PICKED_UP));

        long deliveredOrders = orderRepository.countByStatus(
                Order.OrderStatus.DELIVERED);
        long disputedOrders  = orderRepository.countByStatus(
                Order.OrderStatus.DISPUTED);
        long cancelledOrders = orderRepository.countByStatus(
                Order.OrderStatus.CANCELLED);

        // ─── Today's activity ─────────────────────────
        long todayOrders = orderRepository.countCreatedInRange(
                startOfDay, endOfDay);
        long todayDeliveries = orderRepository
                .countDeliveredInRange(startOfDay, endOfDay);

        // ─── Financial ────────────────────────────────
        BigDecimal totalRevenue =
                ledgerRepository.getPlatformTotalRevenue();
        BigDecimal todayRevenue =
                ledgerRepository.getPlatformRevenueInRange(
                        startOfDay, endOfDay);

        return AdminStatsResponse.builder()
                .totalUsers(totalUsers)
                .totalMerchants(totalMerchants)
                .totalDrivers(totalDrivers)
                .totalCustomers(totalCustomers)
                .blockedDrivers(blockedDrivers)
                .activeDrivers(activeDrivers)
                .totalOrders(totalOrders)
                .pendingOrders(pendingOrders)
                .activeOrders(activeOrders)
                .deliveredOrders(deliveredOrders)
                .disputedOrders(disputedOrders)
                .cancelledOrders(cancelledOrders)
                .totalPlatformRevenue(
                        totalRevenue != null
                        ? totalRevenue : BigDecimal.ZERO)
                .todayRevenue(
                        todayRevenue != null
                        ? todayRevenue : BigDecimal.ZERO)
                .todayOrders(todayOrders)
                .todayDeliveries(todayDeliveries)
                .build();
    }

    // ─────────────────────────────────────────────────
    // USER MANAGEMENT
    // ─────────────────────────────────────────────────

    public List<AdminUserResponse> getAllUsers() {
        return mapUsers(userRepository.findAll());
    }

    public List<AdminUserResponse> getUsersByRole(User.Role role) {
        return mapUsers(userRepository.findByRole(role));
    }

    public List<AdminUserResponse> getAllDrivers() {
        return mapUsers(userRepository.findByRole(User.Role.DRIVER));
    }

    public List<AdminUserResponse> getBlockedDrivers() {
        return mapUsers(
                userRepository.findByRoleAndIsBlockedTrue(User.Role.DRIVER));
    }

    // FIX: this used to live only in AdminController.getPendingDrivers,
    // querying userRepository directly instead of going through this
    // service like every sibling endpoint — easy to miss when changing
    // how a User is projected into AdminUserResponse, since it doesn't
    // look like the others.
    public List<AdminUserResponse> getPendingDrivers() {
        return mapUsers(userRepository.findByRoleAndVerificationStatus(
                User.Role.DRIVER, User.DriverVerificationStatus.SUBMITTED));
    }

    // What a store owes is in the ledger, not on the user like for drivers.
    private List<AdminUserResponse> mapUsers(List<User> users) {
        List<AdminUserResponse> responses = users.stream()
                .map(AdminUserResponse::from)
                .collect(Collectors.toList());
        if (responses.stream().anyMatch(user -> user.getRole() == User.Role.MERCHANT)) {
            Map<Long, BigDecimal> owed = ledgerRepository.storeBalances();
            Map<Long, BigDecimal> today = ledgerRepository.storeCommissionNotBilled();
            responses.stream().filter(user -> user.getRole() == User.Role.MERCHANT).forEach(store -> {
                store.setDebtAmount(owed.getOrDefault(store.getId(), BigDecimal.ZERO));
                store.setCommissionToday(today.getOrDefault(store.getId(), BigDecimal.ZERO));
            });
        }
        return responses;
    }

    private AdminUserResponse toResponse(User user) {
        return mapUsers(List.of(user)).get(0);
    }

    public AdminUserResponse getUserById(Long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("User not found"));
        return toResponse(user);
    }

    // ─── Block user manually ──────────────────────────
    // Admin decides when to block — no auto-block in this system
    @Transactional
    public AdminUserResponse blockUser(Long userId, String reason, Long adminId) {
        requireSomebodyElse(userId, adminId);
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("User not found"));
        user.setIsBlocked(true);
        user.setBlockReason(reason == null || reason.isBlank() ? null : reason.trim());
        userRepository.save(user);

        // FIX: driver_dashboard_screen.dart already has a handler for a
        // "BLOCKED" message on /topic/driver/{id} (stops the GPS stream,
        // disconnects, shows "Account paused") — nothing on the backend
        // ever sent one, so a driver blocked while already online and
        // connected got no proactive signal; the block was only
        // discovered the next time they tried to accept an order.
        stopDriver(user, user.blockedText());
        disconnect(user);

        return toResponse(user);
    }

    // An open app would otherwise go on receiving this user's orders.
    private void disconnect(User user) {
        String email = user.getEmail();
        AfterCommit.run(() -> liveSessions.closeAll(email));
    }

    // Takes a driver who may no longer work out of dispatch and tells an
    // open app to stop. No-op for other roles.
    private void stopDriver(User user, String message) {
        if (user.getRole() != User.Role.DRIVER) {
            return;
        }
        driverService.removeFromDispatch(user);
        messagingTemplate.convertAndSend(
                "/topic/driver/" + user.getId(),
                (Object) java.util.Map.of("type", "BLOCKED", "message", message));
    }

    // ─── Decide about a driver's documents ────────────
    // The driver is told by push, or by SMS without the app.
    @Transactional
    public void approveDriver(Long driverId) {
        User driver = findDriver(driverId);
        // Rides are matched by vehicle: without one the driver would
        // be approved but never offered a ride.
        if (!User.isKnownVehicle(driver.getVehicleType())) {
            throw new BusinessException(
                    "This driver has not chosen a vehicle type yet. "
                            + "Ask them to complete their profile first.");
        }
        driver.setVerificationStatus(User.DriverVerificationStatus.APPROVED);
        driver.setRejectionReason(null);
        userRepository.save(driver);
        tellDriver(driver, "Your driver account is approved. Open the app and go"
                + " online to get orders.");
    }

    @Transactional
    public void rejectDriver(Long driverId, String reason) {
        if (reason == null || reason.isBlank()) {
            throw new BusinessException("Please write the reason, so the driver can correct it.");
        }
        User driver = findDriver(driverId);
        String text = "Your driver application was not accepted. Reason: " + reason.trim()
                + " Please correct it in the app and send it again.";
        communicationService.checkAnnouncement(driver.getPhone(), text);

        driver.setVerificationStatus(User.DriverVerificationStatus.REJECTED);
        driver.setRejectionReason(reason.trim());
        userRepository.save(driver);
        stopDriver(driver, "Your verification was rejected. Please update your documents.");
        tellDriver(driver, text);
    }

    private User findDriver(Long driverId) {
        return userRepository.findById(driverId)
                .orElseThrow(() -> new NotFoundException("Driver not found"));
    }

    private void tellDriver(User driver, String text) {
        String phone = driver.getPhone();
        AfterCommit.run(() -> communicationService.sendPlatformAnnouncement(phone, text));
    }

    // ─── Unblock user manually ────────────────────────
    @Transactional
    public AdminUserResponse unblockUser(Long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("User not found"));
        user.setIsBlocked(false);
        user.setBlockReason(null);
        userRepository.save(user);
        return toResponse(user);
    }

    // ─── Deactivate user account ──────────────────────
    @Transactional
    public AdminUserResponse deactivateUser(Long userId, Long adminId) {
        requireSomebodyElse(userId, adminId);
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("User not found"));
        user.setIsActive(false);
        userRepository.save(user);
        stopDriver(user, "Your account has been deactivated. Contact support.");
        disconnect(user);
        return toResponse(user);
    }

    // ─── Permanently delete a user ────────────────────
    // A real DELETE, not a flag -- for junk/test signups with no real
    // history. A user with any order, catalog, or ledger history can't
    // be hard-deleted without orphaning that history, and Postgres's own
    // FK constraints (RESTRICT, no cascade) already enforce that; this
    // just turns the resulting low-level DataIntegrityViolationException
    // into a clear message instead of a raw 500. flush() forces the
    // DELETE to run inside this try — Hibernate otherwise defers it to
    // commit time, where the exception would escape this method entirely.
    @Transactional
    public void deleteUser(Long userId, Long adminId) {
        requireSomebodyElse(userId, adminId);
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("User not found"));
        String photo = user.getPhotoUrl();
        List<String> documents = Arrays.stream(DriverDocumentType.values())
                .map(type -> type.get(user))
                .filter(Objects::nonNull)
                .toList();
        try {
            userRepository.delete(user);
            userRepository.flush();
        } catch (DataIntegrityViolationException e) {
            throw new BusinessException(
                    "Can't delete this user -- they have existing orders, "
                            + "catalog items, or ledger history. Use Block or "
                            + "Deactivate instead to preserve that history.");
        }
        disconnect(user);
        // The picture is public and the documents are private papers: neither
        // may stay on the disk once the account is gone.
        AfterCommit.run(() -> {
            fileStorageService.deleteImage(photo);
            documents.forEach(fileStorageService::deletePrivateImage);
        });
    }

    // ─────────────────────────────────────────────────
    // ORDER MANAGEMENT
    // ─────────────────────────────────────────────────

    public List<Order> getAllOrders(long before, int limit) {
        return orderRepository.findAllWithDriver(before, Paging.of(limit));
    }

    // ─── Permanently delete an order ──────────────────
    // Same reasoning as deleteUser above: a real DELETE for junk/test
    // orders only. An order with ledger/commission entries or recorded
    // item lines can't be hard-deleted without orphaning that financial
    // or stock-restore history -- Postgres's FK constraints already
    // enforce that; this translates the resulting exception into a
    // clear message instead of a raw 500.
    @Transactional
    public void deleteOrder(Long orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new NotFoundException("Order not found"));
        try {
            orderRepository.delete(order);
            orderRepository.flush();
        } catch (DataIntegrityViolationException e) {
            throw new BusinessException(
                    "Can't delete this order -- it has ledger/commission "
                            + "or stock history. Cancel or resolve it instead "
                            + "to preserve that record.");
        }
    }

    public List<Order> getDisputedOrders() {
        return orderRepository.findByStatusOrderByCreatedAtDesc(
                Order.OrderStatus.DISPUTED);
    }

    // Flags are never cleared, so only the newest are worth a look.
    private static final int REVIEW_QUEUE = 100;

    // ─── O2O orders with a suspiciously low manual price ─
    // (M3 fix) — review queue, not a block.
    public List<Order> getPriceFlaggedOrders() {
        return orderRepository.findByIsPriceFlaggedTrueOrderByCreatedAtDesc(Paging.of(REVIEW_QUEUE));
    }

    // ─── Orders with a flagged delivery distance ──────────
    // (input-hardening) — review queue, not a block.
    public List<Order> getDistanceFlaggedOrders() {
        return orderRepository.findByIsDistanceFlaggedTrueOrderByCreatedAtDesc(Paging.of(REVIEW_QUEUE));
    }

    // ─── All in-progress orders ───────────────────────
    // Returns PENDING + ACCEPTED + PREPARING +
    //         READY_FOR_PICKUP + PICKED_UP
    // These are all orders that are not yet completed/cancelled
    public List<Order> getActiveOrders() {
        return orderRepository.findByStatusInOrderByCreatedAtDesc(
                List.of(
                        Order.OrderStatus.PENDING,
                        Order.OrderStatus.ACCEPTED,
                        Order.OrderStatus.PREPARING,
                        Order.OrderStatus.READY_FOR_PICKUP,
                        Order.OrderStatus.PICKED_UP));
    }

    // ─── Resolve dispute ──────────────────────────────
    // FIX: this used to set the status directly with no
    // state-machine check, no commission recording, and no
    // broadcast — delegates to OrderService.resolveDispute, which
    // owns all of an order's lifecycle side effects (ledger,
    // WebSocket, push), instead of re-implementing a slice of them
    // here with none of the same guarantees.
    public Order resolveDispute(Long orderId,
                                Order.OrderStatus resolution) {
        return orderService.resolveDispute(orderId, resolution);
    }

    // ─────────────────────────────────────────────────
    // FINANCIAL MANAGEMENT
    // ─────────────────────────────────────────────────

    // ─── Settle driver debt ───────────────────────────
    @Transactional
    public LedgerEntry settleDriverDebt(
            Long driverId,
            BigDecimal amount,
            String paymentReference,
            Long adminId) {
        return ledgerService.settleDriverDebt(
                driverId, amount, paymentReference, adminId);
    }

    // ─── Settle merchant commission ───────────────────
    @Transactional
    public LedgerEntry settleMerchantCommission(
            Long merchantId,
            BigDecimal amount,
            String paymentReference,
            Long adminId) {
        return ledgerService.settleMerchantCommission(
                merchantId, amount, paymentReference, adminId);
    }

    // ─── Get driver debt details ──────────────────────
    public AdminUserResponse getDriverDebtDetails(Long driverId) {
        User driver = userRepository.findById(driverId)
                .orElseThrow(() -> new NotFoundException(
                        "Driver not found"));
        return toResponse(driver);
    }

    // ─── Get full platform ledger ─────────────────────
    /** Role and kind may be null for all; userId 0 is everybody. */
    public List<LedgerEntry> getFullLedger(long before, int limit,
            User.Role role, LedgerEntry.Kind kind, long userId) {
        return ledgerRepository.findForAdmin(before,
                role != null ? List.of(role) : List.of(User.Role.values()),
                kind != null ? kind.categories() : List.of(LedgerEntry.EntryCategory.values()),
                userId, Paging.of(limit));
    }

    public LedgerSummary getLedgerSummary() {
        LocalDateTime monthStart = BusinessDay.startOf(BusinessDay.today().withDayOfMonth(1));
        return new LedgerSummary(
                userRepository.sumDriverDebt(),
                ledgerRepository.storeBalances().values().stream()
                        .filter(owed -> owed.signum() > 0)
                        .reduce(BigDecimal.ZERO, BigDecimal::add),
                ledgerRepository.storeCommissionNotBilled().values().stream()
                        .reduce(BigDecimal.ZERO, BigDecimal::add),
                ledgerRepository.sumPaymentsSince(monthStart),
                ledgerRepository.getPlatformRevenueInRange(monthStart, LocalDateTime.now()));
    }

    // ─── Get all driver commission entries ────────────
    public List<LedgerEntry> getAllDriverCommissions() {
        return ledgerRepository.findAllDriverCommissions();
    }
}