package com.faster.backend.controller;

import com.faster.backend.dto.AdminStatsResponse;
import com.faster.backend.dto.AdminUserResponse;
import com.faster.backend.dto.DebtSettlementRequest;
import com.faster.backend.dto.LedgerSummary;
import com.faster.backend.entity.LedgerEntry;
import com.faster.backend.entity.Order;
import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.exception.NotFoundException;
import com.faster.backend.security.AuthenticatedUserResolver;
import com.faster.backend.security.DriverLookupSupport;
import com.faster.backend.service.AdminService;
import com.faster.backend.service.FileStorageService;
import com.faster.backend.service.LedgerService;
import com.faster.backend.service.NameService;
import com.faster.backend.service.ProfilePhotoService;
import com.faster.backend.service.StoreProfileService;
import com.faster.backend.service.StoreReviewService;
import com.faster.backend.util.Paging;
import com.faster.backend.controller.CurrentUserController.NameRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AdminController {

        private final AdminService adminService;
        private final LedgerService ledgerService;
        private final FileStorageService fileStorageService;
        private final com.faster.backend.service.OrderFeedbackService feedbackService;
        private final AuthenticatedUserResolver authResolver;
        private final DriverLookupSupport driverLookupSupport;
        private final NameService nameService;
        private final ProfilePhotoService photoService;
        private final StoreProfileService storeProfileService;
        private final StoreReviewService reviewService;

        // ─────────────────────────────────────────────────
        // DASHBOARD STATS
        // ─────────────────────────────────────────────────

        // GET /api/admin/stats
        @GetMapping("/stats")
        public ResponseEntity<AdminStatsResponse> getStats() {
                return ResponseEntity.ok(
                                adminService.getPlatformStats());
        }

        // GET /api/admin/revenue
        @GetMapping("/revenue")
        public ResponseEntity<?> getRevenue(
                        @RequestParam(required = false) LocalDateTime from,
                        @RequestParam(required = false) LocalDateTime to) {
                return ResponseEntity.ok(
                                ledgerService.getPlatformRevenue(
                                                from, to));
        }

        // ─────────────────────────────────────────────────
        // USER MANAGEMENT
        // ─────────────────────────────────────────────────

        // GET /api/admin/users
        @GetMapping("/users")
        public ResponseEntity<List<AdminUserResponse>> getAllUsers() {
                return ResponseEntity.ok(
                                adminService.getAllUsers());
        }

        // GET /api/admin/users/{id}
        @GetMapping("/users/{id}")
        public ResponseEntity<AdminUserResponse> getUser(@PathVariable Long id) {
                return ResponseEntity.ok(
                                adminService.getUserById(id));
        }

        // GET /api/admin/drivers
        @GetMapping("/drivers")
        public ResponseEntity<List<AdminUserResponse>> getAllDrivers() {
                return ResponseEntity.ok(
                                adminService.getAllDrivers());
        }

        // GET /api/admin/drivers/blocked
        @GetMapping("/drivers/blocked")
        public ResponseEntity<List<AdminUserResponse>> getBlockedDrivers() {
                return ResponseEntity.ok(
                                adminService.getBlockedDrivers());
        }

        // GET /api/admin/merchants
        @GetMapping("/merchants")
        public ResponseEntity<List<AdminUserResponse>> getAllMerchants() {
                return ResponseEntity.ok(
                                adminService.getUsersByRole(
                                                User.Role.MERCHANT));
        }

        // Older apps send no reason.
        public record BlockRequest(@Size(max = 200) String reason) {
        }

        // PATCH /api/admin/users/{id}/block
        @PatchMapping("/users/{id}/block")
        public ResponseEntity<?> blockUser(
                        @PathVariable Long id,
                        @Valid @RequestBody(required = false) BlockRequest request,
                        Authentication auth) {
                AdminUserResponse user = adminService.blockUser(id,
                                request != null ? request.reason() : null, authResolver.resolveId(auth));
                return ResponseEntity.ok(Map.of(
                                "message", "User blocked successfully",
                                "user", user));
        }

        // PATCH /api/admin/users/{id}/name
        // Also for drivers, whose own name is locked once their ID is sent.
        @PatchMapping("/users/{id}/name")
        public ResponseEntity<?> changeUserName(
                        @PathVariable Long id,
                        @Valid @RequestBody NameRequest request) {
                User user = nameService.changeNameByAdmin(id, request.getFullName());
                return ResponseEntity.ok(Map.of(
                                "message", "Name updated",
                                "fullName", user.getFullName()));
        }

        // DELETE /api/admin/users/{id}/photo — take down an unsuitable picture
        @DeleteMapping("/users/{id}/photo")
        public ResponseEntity<?> removeUserPhoto(@PathVariable Long id) {
                photoService.remove(id);
                return ResponseEntity.ok(Map.of("message", "Picture removed"));
        }

        // DELETE /api/admin/users/{id}/cover — the same for the cover of a store
        @DeleteMapping("/users/{id}/cover")
        public ResponseEntity<?> removeStoreCover(@PathVariable Long id) {
                storeProfileService.removeCover(id);
                return ResponseEntity.ok(Map.of("message", "Picture removed"));
        }

        // PATCH /api/admin/users/{id}/unblock
        @PatchMapping("/users/{id}/unblock")
        public ResponseEntity<?> unblockUser(
                        @PathVariable Long id) {
                AdminUserResponse user = adminService.unblockUser(id);
                return ResponseEntity.ok(Map.of(
                                "message", "User unblocked successfully",
                                "user", user));
        }

        // PATCH /api/admin/users/{id}/deactivate
        @PatchMapping("/users/{id}/deactivate")
        public ResponseEntity<?> deactivateUser(
                        @PathVariable Long id,
                        Authentication auth) {
                AdminUserResponse user = adminService.deactivateUser(id, authResolver.resolveId(auth));
                return ResponseEntity.ok(Map.of(
                                "message", "User deactivated successfully",
                                "user", user));
        }

        // DELETE /api/admin/users/{id}
        @DeleteMapping("/users/{id}")
        public ResponseEntity<?> deleteUser(
                        @PathVariable Long id,
                        Authentication auth) {
                adminService.deleteUser(id, authResolver.resolveId(auth));
                return ResponseEntity.ok(Map.of(
                                "message", "User deleted"));
        }

        // ─────────────────────────────────────────────────
        // ORDER MANAGEMENT
        // ─────────────────────────────────────────────────

        // GET /api/admin/orders
        @GetMapping("/orders")
        public ResponseEntity<List<Order>> getAllOrders(
                        @RequestParam(defaultValue = Paging.FROM_THE_NEWEST) long before,
                        @RequestParam(defaultValue = Paging.LIMIT_OF_OLD_APPS) int limit) {
                return ResponseEntity.ok(
                                adminService.getAllOrders(before, limit));
        }

        // DELETE /api/admin/orders/{id}
        @DeleteMapping("/orders/{id}")
        public ResponseEntity<?> deleteOrder(
                        @PathVariable Long id) {
                adminService.deleteOrder(id);
                return ResponseEntity.ok(Map.of(
                                "message", "Order deleted"));
        }

        // GET /api/admin/orders/disputed
        @GetMapping("/orders/disputed")
        public ResponseEntity<List<Order>> getDisputedOrders() {
                return ResponseEntity.ok(
                                adminService.getDisputedOrders());
        }

        // GET /api/admin/orders/price-flagged
        // O2O orders with a suspiciously low manual price (M3 fix) —
        // a review queue, not a block. See PricingService.validateO2OPrice().
        @GetMapping("/orders/price-flagged")
        public ResponseEntity<List<Order>> getPriceFlaggedOrders() {
                return ResponseEntity.ok(
                                adminService.getPriceFlaggedOrders());
        }

        // GET /api/admin/orders/distance-flagged
        // Orders with a flagged delivery distance (input-hardening) —
        // a review queue, not a block. See PricingService
        // .exceedsMaxDeliveryDistance().
        @GetMapping("/orders/distance-flagged")
        public ResponseEntity<List<Order>> getDistanceFlaggedOrders() {
                return ResponseEntity.ok(
                                adminService.getDistanceFlaggedOrders());
        }

        // GET /api/admin/orders/active
        @GetMapping("/orders/active")
        public ResponseEntity<List<Order>> getActiveOrders() {
                return ResponseEntity.ok(
                                adminService.getActiveOrders());
        }

        // PATCH /api/admin/orders/{id}/resolve
        @PatchMapping("/orders/{id}/resolve")
        public ResponseEntity<?> resolveDispute(
                        @PathVariable Long id,
                        @RequestParam Order.OrderStatus resolution) {
                Order order = adminService
                                .resolveDispute(id, resolution);
                return ResponseEntity.ok(Map.of(
                                "message", "Dispute resolved",
                                "orderId", order.getId(),
                                "newStatus", order.getStatus()));
        }

        // ─────────────────────────────────────────────────
        // FINANCIAL MANAGEMENT
        // ─────────────────────────────────────────────────

        // GET /api/admin/ledger
        // Filters: role (DRIVER, MERCHANT), kind (COMMISSION, PAYMENT,
        // CORRECTION) and userId.
        @GetMapping("/ledger")
        public ResponseEntity<List<LedgerEntry>> getFullLedger(
                        @RequestParam(defaultValue = Paging.FROM_THE_NEWEST) long before,
                        @RequestParam(defaultValue = Paging.LIMIT_OF_OLD_APPS) int limit,
                        @RequestParam(required = false) User.Role role,
                        @RequestParam(required = false) LedgerEntry.Kind kind,
                        @RequestParam(defaultValue = "0") long userId) {
                return ResponseEntity.ok(
                                adminService.getFullLedger(before, limit, role, kind, userId));
        }

        // GET /api/admin/ledger/summary
        @GetMapping("/ledger/summary")
        public LedgerSummary getLedgerSummary() {
                return adminService.getLedgerSummary();
        }

        // GET /api/admin/ledger/driver/{id}
        @GetMapping("/ledger/driver/{id}")
        public ResponseEntity<?> getDriverLedger(
                        @PathVariable Long id) {
                return ResponseEntity.ok(
                                ledgerService.getDriverLedger(id)
                                                .stream()
                                                .map(com.faster.backend.dto.LedgerResponse::from)
                                                .collect(java.util.stream.Collectors.toList()));
        }

        // GET /api/admin/ledger/merchant/{id}
        @GetMapping("/ledger/merchant/{id}")
        public ResponseEntity<?> getMerchantLedger(
                        @PathVariable Long id) {
                return ResponseEntity.ok(
                                ledgerService.getMerchantLedger(id)
                                                .stream()
                                                .map(com.faster.backend.dto.LedgerResponse::from)
                                                .collect(java.util.stream.Collectors.toList()));
        }

        // GET /api/admin/drivers/{id}/debt
        @GetMapping("/drivers/{id}/debt")
        public ResponseEntity<?> getDriverDebt(
                        @PathVariable Long id) {
                return ResponseEntity.ok(
                                ledgerService.getDriverDebtSummary(id));
        }

        // PATCH /api/admin/drivers/{id}/settle
        // Admin confirms driver paid their commission
        @PatchMapping("/drivers/{id}/settle")
        public ResponseEntity<?> settleDriverDebt(
                        @PathVariable Long id,
                        @Valid @RequestBody DebtSettlementRequest request,
                        Authentication auth) {

                Long adminId = authResolver.resolveId(auth);

                LedgerEntry entry = adminService
                                .settleDriverDebt(
                                                id,
                                                request.getAmount(),
                                                request.getPaymentReference(),
                                                adminId);

                return ResponseEntity.ok(Map.of(
                                "message",
                                entry.getBalanceAfter().signum() == 0
                                                ? "Everything is paid. The driver can work again."
                                                : "Payment saved. A part is still owed.",
                                "amountPaid", entry.getAmount(),
                                "remainingDebt", entry.getBalanceAfter(),
                                "paymentReference",
                                entry.getPaymentReference()));
        }

        // PATCH /api/admin/merchants/{id}/settle
        // Admin confirms merchant paid commission
        @PatchMapping("/merchants/{id}/settle")
        public ResponseEntity<?> settleMerchantCommission(
                        @PathVariable Long id,
                        @Valid @RequestBody DebtSettlementRequest request,
                        Authentication auth) {

                Long adminId = authResolver.resolveId(auth);

                LedgerEntry entry = adminService
                                .settleMerchantCommission(
                                                id,
                                                request.getAmount(),
                                                request.getPaymentReference(),
                                                adminId);

                return ResponseEntity.ok(Map.of(
                                "message",
                                "Merchant commission settled.",
                                "amountPaid", entry.getAmount(),
                                "remainingBalance", entry.getBalanceAfter(),
                                "paymentReference",
                                entry.getPaymentReference()));
        }

        // ─── Helper ───────────────────────────────────────
        // ─── GET /api/admin/drivers/pending ──────────────────
        // Admin sees drivers waiting for verification
        @GetMapping("/drivers/pending")
        public ResponseEntity<?> getPendingDrivers() {
                return ResponseEntity.ok(adminService.getPendingDrivers());
        }

        // ─── PATCH /api/admin/drivers/{id}/approve ───────────
        @PatchMapping("/drivers/{id}/approve")
        public ResponseEntity<?> approveDriver(
                        @PathVariable Long id) {
                adminService.approveDriver(id);
                return ResponseEntity.ok(Map.of(
                                "message", "Driver approved successfully",
                                "driverId", id));
        }

        public record RejectRequest(
                        @NotBlank(message = "Please write the reason") @Size(max = 200) String reason) {
        }

        // ─── PATCH /api/admin/drivers/{id}/reject ────────────
        @PatchMapping("/drivers/{id}/reject")
        public ResponseEntity<?> rejectDriver(
                        @PathVariable Long id,
                        @Valid @RequestBody(required = false) RejectRequest request,
                        // Apps from before 2027 send it in the address.
                        @RequestParam(name = "reason", required = false) String oldReason) {
                String reason = request != null ? request.reason() : oldReason;
                adminService.rejectDriver(id, reason);
                return ResponseEntity.ok(Map.of(
                                "message", "Driver rejected",
                                "reason", reason));
        }

        // ─────────────────────────────────────────────────
        // GET /api/admin/drivers/{driverId}/documents/{docType}
        // NEW — admin views ANY driver's uploaded document.
        // Already protected by SecurityConfig's
        // /api/admin/** → hasRole("ADMIN") rule, so this
        // endpoint is unreachable without a valid admin JWT.
        // The file itself lives in PRIVATE storage (see
        // FileStorageService) — there is no public URL for
        // it under any circumstance.
        // ─────────────────────────────────────────────────
        @GetMapping("/drivers/{driverId}/documents/{docType}")
        public ResponseEntity<Resource> viewDriverDocument(
                        @PathVariable Long driverId,
                        @PathVariable String docType) {

                com.faster.backend.entity.DriverDocumentType type =
                                com.faster.backend.entity.DriverDocumentType.fromString(docType);
                if (type == null) {
                        throw new BusinessException("Invalid document type");
                }

                User driver = driverLookupSupport.findDriverOrThrow(driverId);

                String relativePath = type.get(driver);
                if (relativePath == null) {
                        throw new NotFoundException(
                                        "This driver has not uploaded that document");
                }

                Resource resource = fileStorageService.loadPrivateImage(relativePath);

                return ResponseEntity.ok()
                                .contentType(MediaType.parseMediaType(
                                                FileStorageService.guessImageContentType(relativePath)))
                                .body(resource);
        }

        // ─────────────────────────────────────────────────
        // FEEDBACK — new "Feedback" category, matching the
        // Ledger section pattern. Every delivered order can
        // have one feedback entry; negative ones need admin
        // attention, so they get their own dedicated queue.
        // ─────────────────────────────────────────────────

        // GET /api/admin/feedback — everything, newest first, with
        // driver/merchant names resolved (see getAllFeedbackForAdmin)
        @GetMapping("/feedback")
        public ResponseEntity<?> getAllFeedback() {
                return ResponseEntity.ok(feedbackService.getAllFeedbackForAdmin());
        }

        // GET /api/admin/feedback/unresolved — the queue that
        // actually needs attention: negative + not yet resolved
        @GetMapping("/feedback/unresolved")
        public ResponseEntity<?> getUnresolvedFeedback() {
                return ResponseEntity.ok(
                                feedbackService.getUnresolvedNegativeFeedback());
        }

        // PATCH /api/admin/feedback/{id}/resolve
        @PatchMapping("/feedback/{id}/resolve")
        public ResponseEntity<?> resolveFeedback(
                        @PathVariable Long id,
                        Authentication auth) {
                Long adminId = authResolver.resolveId(auth);
                feedbackService.resolveFeedback(id, adminId);
                return ResponseEntity.ok(Map.of(
                                "message", "Feedback marked as resolved"));
        }

        // PATCH /api/admin/feedback/{id}/review?hidden=true — a reported review
        @PatchMapping("/feedback/{id}/review")
        public ResponseEntity<?> hideReview(@PathVariable Long id, @RequestParam boolean hidden) {
                reviewService.setHidden(id, hidden);
                return ResponseEntity.ok(Map.of(
                                "message", hidden ? "Review hidden" : "Review is shown"));
        }

        // GET /api/admin/drivers/{id}/rating
        @GetMapping("/drivers/{id}/rating")
        public ResponseEntity<?> getDriverRating(@PathVariable Long id) {
                return ResponseEntity.ok(feedbackService.getDriverRatingSummary(id));
        }

        // GET /api/admin/merchants/{id}/rating
        @GetMapping("/merchants/{id}/rating")
        public ResponseEntity<?> getMerchantRating(@PathVariable Long id) {
                return ResponseEntity.ok(feedbackService.getMerchantRatingSummary(id));
        }
}
