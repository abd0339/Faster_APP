package com.faster.backend.dto;

import java.math.BigDecimal;

/**
 * The money of the platform at a glance. storesToday is the commission of
 * delivered store orders that the coming night adds to what the stores owe.
 */
public record LedgerSummary(BigDecimal driversOwe, BigDecimal storesOwe, BigDecimal storesToday,
        BigDecimal receivedThisMonth, BigDecimal earnedThisMonth) {
}
