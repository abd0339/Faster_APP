package com.faster.backend.dto;

import java.math.BigDecimal;

/** The numbers a driver or a store sees about all of its orders. */
public record OrderSummary(long active, long delivered, BigDecimal deliveryFees) {
}
