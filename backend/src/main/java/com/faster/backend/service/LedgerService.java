package com.faster.backend.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.faster.backend.entity.LedgerEntry;
import com.faster.backend.entity.Order;
import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.exception.NotFoundException;
import com.faster.backend.repository.LedgerRepository;
import com.faster.backend.repository.OrderRepository;
import com.faster.backend.repository.UserRepository;
import com.faster.backend.util.AfterCommit;
import com.faster.backend.util.BusinessDay;
import com.faster.backend.util.Paging;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class LedgerService {

    private final LedgerRepository ledgerRepository;
    private final UserRepository userRepository;
    private final SimpMessagingTemplate messagingTemplate;
    private final PricingService pricingService;
    private final OrderRepository orderRepository;
    private final LocationService locationService;

    // Self-injected proxy reference. recordDailyMerchantCommissions()
    // below calls recordMerchantDailyCommission() in a loop — calling
    // that through `this` is a plain Java method call that never goes
    // through Spring's transactional proxy, so its own @Transactional
    // would be silently ignored and the whole loop would run (and hold
    // every merchant's pessimistic lock) inside ONE shared transaction.
    // Calling through `self` instead routes back through the proxy, so
    // each iteration gets (and releases) its own transaction. @Lazy
    // breaks the circular-dependency-at-construction problem this
    // creates. Field/setter injection (not part of the Lombok
    // constructor above, which only takes `final` fields) is used
    // deliberately so this doesn't become a required constructor arg.
    @Lazy
    @Autowired
    private LedgerService self;

    // FIX: @Scheduled(zone="Asia/Beirut") below only controls WHEN the
    // job fires — it does NOT change what an unzoned LocalDate.now()
    // call inside the method body resolves to, which is the JVM's
    // actual default zone (confirmed UTC in this deployment — no TZ
    // env var or -Duser.timezone flag anywhere in the repo). Beirut is
    // UTC+2/+3, so for the first ~2 hours after Beirut midnight, an
    // unzoned "today"/"yesterday" was silently still the day before
    // the one Beirut had already started. Use BusinessDay for anything
    // in this class that means a Beirut calendar day.

    // ─────────────────────────────────────────────────
    // DRIVER — Record commission on delivery
    // Called automatically by OrderService when order = DELIVERED
    //
    // BUSINESS RULE:
    //   - 20% of delivery fee is recorded as DEBIT on the driver
    //   - Driver debt accumulates with NO automatic blocking
    //   - Admin reviews debts daily via dashboard
    //   - Admin manually blocks driver when they decide to collect
    //   - Admin manually unblocks after payment confirmed
    // ─────────────────────────────────────────────────
    @Transactional
    public LedgerEntry recordDriverCommission(Order order) {

        if (order.getDriver() == null) return null;

        // Locked fetch, not the lazy-loaded order.getDriver() — holds
        // the row lock until commit, so a concurrent commission/
        // settlement call for the SAME driver blocks until this
        // transaction finishes instead of racing on debtAmount. Two
        // concurrent calls for the SAME order share the same driver,
        // so they share this lock too — which is what makes the
        // duplicate-recording check below race-free rather than a
        // plain check-then-act.
        User driver = userRepository.findByIdForUpdate(order.getDriver().getId())
                .orElseThrow(() -> new NotFoundException("Driver not found"));

        // Prevent double-recording if called twice for same order.
        // Evaluated AFTER acquiring the lock above — see the comment
        // there for why that ordering is what makes this check safe
        // under concurrency instead of just narrowing the window.
        if (ledgerRepository.existsByOrderIdAndCategory(
                order.getId(),
                LedgerEntry.EntryCategory.DRIVER_COMMISSION)) {
            // Already recorded — return silently, do not throw
            // This is a safety guard, not an error state
            log.warn("Commission already recorded for order {} — skipping.",
                    order.getId());
            return null;
        }

        // Commission — rate now lives on PricingService (shared with
        // OrderService's own estimate of this same figure at order
        // creation, so the two can no longer silently disagree — see
        // PricingService.calculateDriverCommission's own doc).
        BigDecimal commission = pricingService
                .calculateDriverCommission(order.getDeliveryFee());

        // Current debt from users table (source of truth)
        BigDecimal currentDebt = driver.getDebtAmount() != null
                ? driver.getDebtAmount()
                : BigDecimal.ZERO;

        // New accumulated debt
        BigDecimal newDebt = currentDebt
                .add(commission)
                .setScale(2, RoundingMode.HALF_UP);

        // ─── Create ledger entry ──────────────────────
        LedgerEntry entry = LedgerEntry.builder()
                .user(driver)
                .order(order)
                .type(LedgerEntry.EntryType.DEBIT)
                .category(LedgerEntry.EntryCategory.DRIVER_COMMISSION)
                .deliveryFee(order.getDeliveryFee())
                .amount(commission)
                .balanceAfter(newDebt)
                .description(
                        "Commission " + formatRatePercent(pricingService.getDriverCommissionRate())
                        + " of delivery fee $"
                        + order.getDeliveryFee()
                        + " for order "
                        + order.getTrackingCode())
                .build();

        ledgerRepository.save(entry);

        // ─── Update driver debt in users table ────────
        driver.setDebtAmount(newDebt);
        userRepository.save(driver);
        syncDebt(driver.getId(), newDebt);

        // ─── Notify driver of commission recorded ─────
        // No blocking — just informational notification
        messagingTemplate.convertAndSend(
                "/topic/driver/" + driver.getId(),
                (Object) Map.of(
                        "type", "COMMISSION_RECORDED",
                        "message", "Commission $" + commission
                                + " recorded for order "
                                + order.getTrackingCode()
                                + ". Total due: $" + newDebt,
                        "commissionAmount", commission,
                        "totalDebt", newDebt,
                        "orderTrackingCode", order.getTrackingCode()));

        // ─── Notify admin dashboard of new debt ───────
        // Admin reviews this and decides when to collect
        messagingTemplate.convertAndSend(
                "/topic/admin/driver-debts",
                (Object) Map.of(
                        "type", "DRIVER_COMMISSION_RECORDED",
                        "driverId", driver.getId(),
                        "driverName", driver.getFullName(),
                        "orderTrackingCode", order.getTrackingCode(),
                        "commissionAmount", commission,
                        "totalDebt", newDebt,
                        "message", "Driver " + driver.getFullName()
                                + " now owes $" + newDebt));

        log.info("💰 Commission ${} recorded for driver {} | Total debt: ${} | Order: {}",
                commission, driver.getId(), newDebt, order.getId());

        return entry;
    }

    // ─────────────────────────────────────────────────
    // DRIVER — Admin settles driver debt manually
    // Admin confirms payment received via OMT/WishMoney
    // Then calls this to reset debt and unblock driver
    // ─────────────────────────────────────────────────
    @Transactional
    public LedgerEntry settleDriverDebt(
            Long driverId,
            BigDecimal amountPaid,
            String paymentReference,
            Long adminId) {

        // Locked fetch — see recordDriverCommission for why this
        // specific row lock is what prevents a concurrent commission
        // recording for this driver from racing with this settlement.
        User driver = userRepository
                .findByIdForUpdate(driverId)
                .orElseThrow(() -> new NotFoundException(
                        "Driver not found"));

        if (driver.getRole() != User.Role.DRIVER) {
            throw new BusinessException("User is not a driver");
        }

        if (amountPaid == null ||
                amountPaid.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(
                    "Payment amount must be greater than 0");
        }

        // A compareTo against ZERO never screens scale — the subtract()
        // below forces scale realignment unconditionally, so a dangerous
        // scale must be rejected explicitly before it runs.
        pricingService.rejectIfScaleIsDangerous(amountPaid);

        // New balance after payment
        BigDecimal newBalance = balanceAfterPayment(
                driver.getDebtAmount(), amountPaid);

        // ─── Create credit ledger entry ───────────────
        LedgerEntry entry = LedgerEntry.builder()
                .user(driver)
                .type(LedgerEntry.EntryType.CREDIT)
                .category(LedgerEntry.EntryCategory.DRIVER_SETTLEMENT)
                .amount(amountPaid)
                .balanceAfter(newBalance)
                .description(
                        "Debt settlement: $"
                        + amountPaid
                        + " received via OMT/WishMoney")
                .paymentReference(paymentReference)
                .processedBy(adminId)
                .build();

        LedgerEntry saved = ledgerRepository.save(entry);

        // FIX: this used to clear isBlocked unconditionally on ANY
        // payment, including a trivially small partial one — a driver
        // blocked for $500 could pay $0.01 and be told "Account
        // reactivated" while still owing $499.99, with no re-block
        // mechanism anywhere in the codebase. Only a payment that
        // actually brings the balance to zero reactivates the account;
        // a partial payment still reduces debtAmount (so it's credited)
        // but leaves isBlocked untouched.
        boolean fullySettled = newBalance.compareTo(BigDecimal.ZERO) <= 0;

        driver.setDebtAmount(newBalance);
        if (fullySettled) {
            driver.setIsBlocked(false);
            driver.setBlockReason(null);
        }
        userRepository.save(driver);
        syncDebt(driverId, newBalance);

        // ─── Notify driver of the payment ─────────────
        messagingTemplate.convertAndSend(
                "/topic/driver/" + driverId,
                (Object) (fullySettled
                        ? Map.of(
                                "type", "ACCOUNT_REACTIVATED",
                                "message",
                                "Payment of $" + amountPaid
                                + " received. Your account is active. "
                                + "Remaining balance: $" + newBalance,
                                "amountPaid", amountPaid,
                                "remainingDebt", newBalance)
                        : Map.of(
                                "type", "PARTIAL_PAYMENT_RECEIVED",
                                "message",
                                "Payment of $" + amountPaid
                                + " received. Remaining balance: $" + newBalance
                                + ". Your account stays paused until the full "
                                + "balance is settled.",
                                "amountPaid", amountPaid,
                                "remainingDebt", newBalance)));

        log.info("✅ Driver {} settled ${} | Remaining debt: ${} | Fully settled: {} | Ref: {}",
                driver.getId(), amountPaid, newBalance, fullySettled, paymentReference);

        return saved;
    }

    // ─────────────────────────────────────────────────
    // DAILY JOB — Send admin a summary of all driver debts
    // Runs every day at midnight Beirut time
    // Admin uses this to decide who to collect from / block
    // ─────────────────────────────────────────────────
    @Scheduled(cron = "0 0 0 * * *", zone = "Asia/Beirut")
    @Transactional
    public void recordDailyDriverCommissionSummary() {
        List<User> drivers = userRepository
                .findByRoleAndIsActiveTrue(User.Role.DRIVER);

        for (User driver : drivers) {
            BigDecimal debt = driver.getDebtAmount() != null
                    ? driver.getDebtAmount()
                    : BigDecimal.ZERO;

            if (debt.compareTo(BigDecimal.ZERO) > 0) {
                // Push to admin dashboard for review
                messagingTemplate.convertAndSend(
                        "/topic/admin/driver-debts",
                        (Object) Map.of(
                                "type", "DAILY_DEBT_SUMMARY",
                                "driverId", driver.getId(),
                                "driverName", driver.getFullName(),
                                "totalDebt", debt,
                                "isBlocked",
                                Boolean.TRUE.equals(
                                        driver.getIsBlocked()),
                                "date", BusinessDay.today().toString(),
                                "message", "Driver "
                                        + driver.getFullName()
                                        + " has outstanding debt of $"
                                        + debt));
            }
        }

        log.info("📊 Daily driver debt summary sent to admin dashboard");
    }

    // ─────────────────────────────────────────────────
    // MERCHANT — Record daily commission
    // Runs automatically every day at midnight
    // Records 10% of that day's total delivered sales
    // ─────────────────────────────────────────────────
    // Deliberately NOT @Transactional — each merchant is handled by
    // the @Transactional recordMerchantDailyCommission() below, called
    // through `self` so every iteration gets its own transaction (and
    // releases its own row lock) independently. If this outer method
    // were transactional too, every call made through `this` would
    // just join that one shared transaction regardless, and a call
    // made through `self` would too since REQUIRED joins whatever
    // transaction is already active — so the only way to get real
    // per-merchant isolation is to not start one here at all.
    @Scheduled(cron = "0 0 0 * * *", zone = "Asia/Beirut")
    public void recordDailyMerchantCommissions() {

        LocalDate yesterday = BusinessDay.today().minusDays(1);

        // Also the deactivated ones: their last sales still have to be billed.
        List<User> merchants = userRepository.findByRole(User.Role.MERCHANT);

        for (User merchant : merchants) {
            try {
                // Through `self`, not `this` — see the field comment
                // above and the method comment on
                // recordDailyMerchantCommissions for why.
                self.recordMerchantDailyCommission(
                        merchant, yesterday);
            } catch (Exception e) {
                log.error("Failed to record commission for merchant {}: {}",
                        merchant.getId(), e.getMessage());
            }
        }
    }

    // ─── Record commission for one merchant for one day ──
    @Transactional
    public LedgerEntry recordMerchantDailyCommission(
            User merchant,
            LocalDate day) {

        // Locked fetch — merchant balance has no dedicated column
        // (it's derived from the latest ledger row), so there's
        // nothing to row-lock that the balance read actually depends
        // on. Locking the merchant's own User row anyway turns it
        // into a per-merchant mutex: a concurrent settleMerchantCommission
        // call for the SAME merchant blocks until this transaction
        // commits, instead of both reading the same "latest balance"
        // and one silently overwriting the other's effect.
        userRepository.findByIdForUpdate(merchant.getId())
                .orElseThrow(() -> new NotFoundException("Merchant not found"));

        // Marked as billed in this transaction, so each order is charged
        // exactly once.
        List<Order> orders = orderRepository.findUnbilledDeliveries(
                merchant.getId(), BusinessDay.endOf(day));
        orders.forEach(order -> order.setMerchantCommissionBilled(true));
        orderRepository.saveAll(orders);

        BigDecimal dailySales = orders.stream()
                .map(Order::getTotalPrice)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (dailySales.signum() == 0) {
            return null; // Nothing to charge
        }

        // Rounded per order, the same way a refund of one order is, so a
        // refund always gives back exactly what was charged for it.
        BigDecimal commission = orders.stream()
                .map(order -> pricingService.calculateMerchantCommission(order.getTotalPrice()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        String ratePercent = formatRatePercent(pricingService.getMerchantCommissionRate());

        // Get current merchant ledger balance
        BigDecimal currentBalance = ledgerRepository
                .getLatestBalance(merchant.getId());
        if (currentBalance == null) {
            currentBalance = BigDecimal.ZERO;
        }

        BigDecimal newBalance = currentBalance
                .add(commission)
                .setScale(2, RoundingMode.HALF_UP);

        LedgerEntry entry = LedgerEntry.builder()
                .user(merchant)
                .type(LedgerEntry.EntryType.DEBIT)
                .category(LedgerEntry.EntryCategory.MERCHANT_COMMISSION)
                .amount(commission)
                .balanceAfter(newBalance)
                .description(
                        "Daily commission " + ratePercent + " of $"
                        + dailySales + " sales on "
                        + day)
                .build();

        LedgerEntry saved = ledgerRepository.save(entry);

        // Notify admin dashboard
        messagingTemplate.convertAndSend(
                "/topic/admin/merchant-commissions",
                (Object) Map.of(
                        "type", "MERCHANT_COMMISSION_RECORDED",
                        "merchantId", merchant.getId(),
                        "merchantName", merchant.getFullName(),
                        "dailySales", dailySales,
                        "commission", commission,
                        "date", day.toString(),
                        "message", "Merchant " + merchant.getFullName()
                                + " owes $" + commission
                                + " (" + ratePercent + " of $" + dailySales + ")"));

        log.info("🏪 Merchant {} commission: ${} ({} of ${} sales)",
                merchant.getId(), commission, ratePercent, dailySales);

        return saved;
    }

    // ─────────────────────────────────────────────────
    // REFUND — A delivered order was voided after a dispute
    // Credits back whatever commission was already charged for it. If the
    // debt was settled in the meantime the balance goes below zero, which
    // is a credit towards the next commission.
    // ─────────────────────────────────────────────────
    @Transactional
    public void refundCommissions(Order order) {
        ledgerRepository.findFirstByOrderIdAndCategory(
                order.getId(), LedgerEntry.EntryCategory.DRIVER_COMMISSION)
                .ifPresent(charged -> refundDriver(order, charged.getAmount()));

        if (order.getMerchant() != null
                && Boolean.TRUE.equals(order.getMerchantCommissionBilled())) {
            refundMerchant(order);
        }
    }

    private void refundDriver(Order order, BigDecimal amount) {
        User driver = userRepository.findByIdForUpdate(order.getDriver().getId())
                .orElseThrow(() -> new NotFoundException("Driver not found"));
        BigDecimal debt = driver.getDebtAmount() != null
                ? driver.getDebtAmount() : BigDecimal.ZERO;
        BigDecimal newDebt = debt.subtract(amount);

        saveRefund(driver, order, amount, newDebt);
        driver.setDebtAmount(newDebt);
        userRepository.save(driver);
        syncDebt(driver.getId(), newDebt);

        Long driverId = driver.getId();
        AfterCommit.run(() -> messagingTemplate.convertAndSend(
                "/topic/driver/" + driverId,
                (Object) Map.of("type", "COMMISSION_RECORDED",
                        "message", "Commission $" + amount
                                + " refunded for order " + order.getTrackingCode(),
                        "totalDebt", newDebt)));
    }

    private void refundMerchant(Order order) {
        User merchant = userRepository.findByIdForUpdate(order.getMerchant().getId())
                .orElseThrow(() -> new NotFoundException("Merchant not found"));
        BigDecimal amount = pricingService.calculateMerchantCommission(order.getTotalPrice());
        BigDecimal balance = ledgerRepository.getLatestBalance(merchant.getId());

        saveRefund(merchant, order, amount,
                (balance != null ? balance : BigDecimal.ZERO).subtract(amount));
        order.setMerchantCommissionBilled(false);
        orderRepository.save(order);
    }

    private void saveRefund(User user, Order order, BigDecimal amount, BigDecimal balance) {
        ledgerRepository.save(LedgerEntry.builder()
                .user(user)
                .order(order)
                .type(LedgerEntry.EntryType.CREDIT)
                .category(LedgerEntry.EntryCategory.REFUND)
                .amount(amount)
                .balanceAfter(balance)
                .description("Commission refund for cancelled order "
                        + order.getTrackingCode())
                .build());
    }

    // ─────────────────────────────────────────────────
    // MERCHANT — Admin settles merchant commission
    // ─────────────────────────────────────────────────
    @Transactional
    public LedgerEntry settleMerchantCommission(
            Long merchantId,
            BigDecimal amountPaid,
            String paymentReference,
            Long adminId) {

        // Locked fetch — see recordMerchantDailyCommission for why
        // this row lock is the mutex that keeps this settlement from
        // racing a concurrent commission recording for this merchant.
        User merchant = userRepository
                .findByIdForUpdate(merchantId)
                .orElseThrow(() -> new NotFoundException(
                        "Merchant not found"));

        if (merchant.getRole() != User.Role.MERCHANT) {
            throw new BusinessException("User is not a store");
        }

        if (amountPaid == null ||
                amountPaid.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(
                    "Payment amount must be greater than 0");
        }

        // See settleDriverDebt's identical guard above — subtract()
        // forces scale realignment regardless of magnitude.
        pricingService.rejectIfScaleIsDangerous(amountPaid);

        BigDecimal newBalance = balanceAfterPayment(
                ledgerRepository.getLatestBalance(merchantId), amountPaid);

        LedgerEntry entry = LedgerEntry.builder()
                .user(merchant)
                .type(LedgerEntry.EntryType.CREDIT)
                .category(LedgerEntry.EntryCategory.MERCHANT_SETTLEMENT)
                .amount(amountPaid)
                .balanceAfter(newBalance)
                .description(
                        "Merchant commission payment $"
                        + amountPaid + " received")
                .paymentReference(paymentReference)
                .processedBy(adminId)
                .build();

        LedgerEntry saved = ledgerRepository.save(entry);
        AfterCommit.run(() -> messagingTemplate.convertAndSend(
                "/topic/merchant/" + merchantId,
                (Object) Map.of("type", "PAYMENT_RECEIVED",
                        "message", "Payment of $" + amountPaid + " received. "
                                + (newBalance.signum() == 0 ? "Your commission is paid."
                                        : "Still due: $" + newBalance + "."),
                        "remainingDebt", newBalance)));
        return saved;
    }

    private static final int NEWEST = 500;

    // ─────────────────────────────────────────────────
    // GET LEDGER — Driver sees own history
    // ─────────────────────────────────────────────────
    public List<LedgerEntry> getDriverLedger(Long driverId) {
        return ledgerRepository
                .findByUserIdOrderByCreatedAtDesc(driverId, Paging.of(NEWEST));
    }

    // ─────────────────────────────────────────────────
    // GET LEDGER — Merchant sees own history
    // ─────────────────────────────────────────────────
    public List<LedgerEntry> getMerchantLedger(Long merchantId) {
        return ledgerRepository
                .findByUserIdOrderByCreatedAtDesc(merchantId, Paging.of(NEWEST));
    }

    // ─────────────────────────────────────────────────
    // GET CURRENT DEBT — Driver
    // ─────────────────────────────────────────────────
    public Map<String, Object> getDriverDebtSummary(Long driverId) {
        User driver = userRepository.findById(driverId)
                .orElseThrow(() ->
                        new NotFoundException("Driver not found"));

        BigDecimal debt = driver.getDebtAmount() != null
                ? driver.getDebtAmount()
                : BigDecimal.ZERO;

        boolean isBlocked = Boolean.TRUE.equals(driver.getIsBlocked());

        return Map.of(
                "driverId", driverId,
                "currentDebt", debt,
                "isBlocked", isBlocked,
                "currency", "USD",
                "paymentMethods", List.of("OMT", "WishMoney"),
                "message", isBlocked
                        ? driver.blockedText()
                        : "Account active. Accumulated commission: $"
                                + debt);
    }

    // ─────────────────────────────────────────────────
    // WHAT A STORE OWES
    // "today" is the commission of delivered orders that the coming night
    // adds to currentDebt.
    // ─────────────────────────────────────────────────
    public Map<String, Object> getStoreDebtSummary(Long merchantId) {
        BigDecimal owed = ledgerRepository.getLatestBalance(merchantId);
        return Map.of(
                "currentDebt", owed != null ? owed : BigDecimal.ZERO,
                "today", ledgerRepository.storeCommissionNotBilled()
                        .getOrDefault(merchantId, BigDecimal.ZERO),
                "ratePercent", formatRatePercent(pricingService.getMerchantCommissionRate()),
                "currency", "USD",
                "paymentMethods", List.of("OMT", "WishMoney"));
    }

    // ─────────────────────────────────────────────────
    // PLATFORM REVENUE SUMMARY (admin)
    // ─────────────────────────────────────────────────
    public Map<String, Object> getPlatformRevenue(
            LocalDateTime from,
            LocalDateTime to) {

        BigDecimal totalRevenue = from != null && to != null
                ? ledgerRepository.getPlatformRevenueInRange(from, to)
                : ledgerRepository.getPlatformTotalRevenue();

        // FIX: every other money value in this class is rescaled before
        // being surfaced (recordDriverCommission, settleDriverDebt,
        // recordMerchantDailyCommission, settleMerchantCommission all
        // call setScale) — this raw SUM() aggregate was the one figure
        // skipping that convention, and a SQL SUM() can come back at a
        // different scale depending on dialect/driver.
        totalRevenue = (totalRevenue != null ? totalRevenue : BigDecimal.ZERO)
                .setScale(2, RoundingMode.HALF_UP);

        return Map.of(
                "totalRevenue", totalRevenue,
                "currency", "USD",
                "from", from != null ? from.toString() : "all time",
                "to", to != null ? to.toString() : "now");
    }

    // What is left after a payment. More than the debt is refused: there is no
    // credit, so the rest would be lost from the books.
    private static BigDecimal balanceAfterPayment(BigDecimal currentBalance, BigDecimal amountPaid) {
        BigDecimal owed = (currentBalance != null ? currentBalance : BigDecimal.ZERO)
                .setScale(2, RoundingMode.HALF_UP);
        if (owed.signum() <= 0) {
            throw new BusinessException("Nothing is owed right now.");
        }
        if (amountPaid.compareTo(owed) > 0) {
            throw new BusinessException(
                    "Only $" + owed + " is owed. Enter this amount or less.");
        }
        return owed.subtract(amountPaid).setScale(2, RoundingMode.HALF_UP);
    }

    // FIX: the ledger description/notification text for both commission
    // types used to hardcode "20%"/"10%" as literal strings — if either
    // rate were ever changed (now both live on PricingService), the
    // debited amount would update correctly but these strings would
    // keep saying the old percentage forever, a self-inconsistent audit
    // record for a real-money ledger. Formatting from the rate itself
    // means the text can't drift from the math that produced it.
    private String formatRatePercent(BigDecimal rate) {
        return rate.multiply(new BigDecimal("100"))
                .stripTrailingZeros()
                .toPlainString() + "%";
    }

    // Matching filters drivers by debt from Redis, without the database.
    private void syncDebt(Long driverId, BigDecimal debt) {
        AfterCommit.run(() -> locationService.updateDebt(driverId, debt));
    }
}
