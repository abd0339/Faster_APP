package com.faster.backend.service;

import com.faster.backend.util.AfterCommit;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.exception.NotFoundException;
import com.faster.backend.repository.OrderRepository;
import com.faster.backend.repository.UserRepository;

import lombok.RequiredArgsConstructor;

import java.util.Map;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class DriverService {

    private final UserRepository userRepository;
    private final OrderRepository orderRepository;
    private final LocationService locationService;
    private final SimpMessagingTemplate messagingTemplate;

    // ─── Toggle driver online with GPS + mode ─────────
    @Transactional
    public User goOnline(Long driverId,
            double lat,
            double lng,
            String mode) {

        User driver = getDriver(driverId);

        // Check if driver is blocked (debt >= $20)
        if (Boolean.TRUE.equals(driver.getIsBlocked())) {
            throw new BusinessException(
                    "Your account is paused due to unpaid " +
                            "commission. Please settle via " +
                            "OMT or WishMoney.");
        }
        // Check if driver is verified by admin
        if (driver.getVerificationStatus() != User.DriverVerificationStatus.APPROVED) {
            throw new BusinessException(
                    "Your account is pending verification. " +
                            "Please complete your profile and wait " +
                            "for admin approval.");
        }

        // Validate mode
        User.DriverMode driverMode;
        try {
            driverMode = User.DriverMode
                    .valueOf(mode.toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BusinessException(
                    "Invalid mode. Use: PEOPLE, " +
                            "PACKAGE, or HYBRID");
        }

        // Update DB
        driver.setIsOnline(true);
        driver.setDriverMode(driverMode);
        userRepository.save(driver);

        // Store GPS in Redis
        locationService.driverOnline(
                driverId, lat, lng, mode,
                driver.getVehicleType(), driver.getDebtAmount());

        return driver;
    }

    // ─── Driver goes offline ──────────────────────────
    @Transactional
    public User goOffline(Long driverId) {
        // Locked, so an order accepted at the same moment is seen.
        User driver = requireDriver(userRepository.findByIdForUpdate(driverId));
        if (orderRepository.driverHasActiveOrder(driverId)) {
            throw new BusinessException(
                    "Finish your current order before you go offline.");
        }

        removeFromDispatch(driver);

        return driver;
    }

    // ─── Stop offering orders to a driver ─────────────
    // Also used when an admin blocks, rejects or deactivates a driver: GPS
    // updates keep presence alive, so it has to be ended explicitly. Must be
    // called inside a transaction that saves the driver.
    //
    // Redis is cleared only after the commit. Earlier, a GPS update could
    // still read isOnline=true from the database and restore the presence.
    @Transactional
    public void removeFromDispatch(User driver) {
        driver.setIsOnline(false);
        userRepository.save(driver);

        Long driverId = driver.getId();
        AfterCommit.run(() -> locationService.driverOffline(driverId));
    }

    // ─── Record a GPS update ──────────────────────────
    // Presence in Redis expires after a connection gap (tunnel, locked
    // phone) or is lost if Redis restarts. The database still knows the
    // driver chose to be online, so the next GPS update restores them
    // instead of being dropped. Returns false if they are not online.
    //
    // Not @Transactional: this runs for every GPS update and normally only
    // touches Redis, so it should not hold a database connection.
    public boolean recordLocation(Long driverId, double lat, double lng) {
        if (!keepOnline(driverId, lat, lng)) {
            return false;
        }
        Long orderId = locationService.liveOrder(driverId);
        if (orderId != null) {
            // Not on the order's own topic, which its store may also hear.
            messagingTemplate.convertAndSend("/topic/driver-position/" + orderId,
                    (Object) Map.<String, Object>of("orderId", orderId, "lat", lat, "lng", lng));
        }
        return true;
    }

    private boolean keepOnline(Long driverId, double lat, double lng) {
        if (locationService.updateLocation(driverId, lat, lng)) {
            return true;
        }

        User driver = getDriver(driverId);
        if (!Boolean.TRUE.equals(driver.getIsOnline())
                || Boolean.TRUE.equals(driver.getIsBlocked())
                || driver.getVerificationStatus() != User.DriverVerificationStatus.APPROVED
                || driver.getDriverMode() == null) {
            return false;
        }

        locationService.driverOnline(
                driverId, lat, lng, driver.getDriverMode().name(),
                driver.getVehicleType(), driver.getDebtAmount());
        return true;
    }

    // ─── Switch mode while online ─────────────────────
    @Transactional
    public User switchMode(Long driverId,
            String newMode,
            double lat,
            double lng) {

        User driver = getDriver(driverId);

        if (!driver.getIsOnline()) {
            throw new BusinessException(
                    "You must be online to switch mode");
        }

        User.DriverMode driverMode;
        try {
            driverMode = User.DriverMode
                    .valueOf(newMode.toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BusinessException(
                    "Invalid mode. Use: PEOPLE, " +
                            "PACKAGE, or HYBRID");
        }

        // Remove from old GeoSets
        locationService.driverOffline(driverId);

        // Re-add to new GeoSets
        locationService.driverOnline(
                driverId, lat, lng, newMode,
                driver.getVehicleType(), driver.getDebtAmount());

        // Update DB
        driver.setDriverMode(driverMode);
        userRepository.save(driver);

        return driver;
    }

    // ─── Helper ───────────────────────────────────────
    private User getDriver(Long driverId) {
        return requireDriver(userRepository.findById(driverId));
    }

    private static User requireDriver(Optional<User> found) {
        User driver = found
                .orElseThrow(() -> new NotFoundException("Driver not found"));

        if (driver.getRole() != User.Role.DRIVER) {
            throw new BusinessException(
                    "User is not a driver");
        }

        return driver;
    }
}