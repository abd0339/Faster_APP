package com.faster.backend.dto;

import org.hibernate.Hibernate;

import com.faster.backend.entity.Order;
import com.faster.backend.entity.User;

/** What the other people of an order see of its driver. */
public record OrderDriver(Long id, String fullName, String phone, String photoUrl,
        String vehicleType, String vehiclePlate) {

    /** Null without a driver, and where the query did not load them. */
    public static OrderDriver of(Order order) {
        User driver = order.getDriver();
        if (driver == null || !Hibernate.isInitialized(driver)) {
            return null;
        }
        return new OrderDriver(driver.getId(), driver.getFullName(),
                order.carried() ? driver.getPhone() : null,
                driver.getPhotoUrl(), driver.getVehicleType(), driver.getVehiclePlate());
    }
}
