package com.faster.backend.entity;

public enum RideVehicle {
    MOTO,
    CAR,
    TOKTOK;

    /**
     * Whether a driver registered with {@code driverVehicleType} (MOTO / CAR /
     * TOKTOK / VAN) can serve a ride priced for this vehicle. Customers cannot
     * request a van, so van drivers serve car rides.
     */
    public boolean isServedBy(String driverVehicleType) {
        return name().equalsIgnoreCase(driverVehicleType)
                || (this == CAR && "VAN".equalsIgnoreCase(driverVehicleType));
    }
}
