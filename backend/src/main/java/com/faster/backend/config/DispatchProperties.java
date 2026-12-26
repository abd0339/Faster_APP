package com.faster.backend.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * How orders are offered to drivers: in waves of growing radius, so the
 * closest drivers get the first chance and nobody waits for one driver at a
 * time. All values come from application.properties (prefix "dispatch").
 */
@Data
@Component
@ConfigurationProperties(prefix = "dispatch")
public class DispatchProperties {

    /** Seconds a driver stays matchable after their last GPS update. */
    private long presenceSeconds = 120;

    /** Drivers owing more than this get no offers. */
    private BigDecimal maxDriverDebt = new BigDecimal("20.00");

    /** Nearest drivers read first in a wave; more follow if too few are free. */
    private int candidateLimit = 25;

    /** After this many seconds without an accept the customer is told. */
    private long giveUpAfterSeconds = 35;

    /** Offers to one wave's drivers expire after this, if undelivered. */
    private long offerExpirySeconds = 600;

    /** Until then drivers who come online still get a waiting order; then it is closed. */
    private long closeAfterMinutes = 60;

    /** The same for an order the store has already prepared; support is told after closeAfterMinutes. */
    private long closePreparedAfterMinutes = 120;

    /** A driver gets waiting orders this long after going online, once their app is listening. */
    private long reofferSettleSeconds = 10;

    private List<Wave> waves = new ArrayList<>(List.of(
            new Wave(3, 5, 0),
            new Wave(8, 5, 10),
            new Wave(15, 8, 20)));

    @Data
    public static class Wave {
        private double radiusKm;
        private int drivers;
        private long atSeconds;

        public Wave() {
        }

        public Wave(double radiusKm, int drivers, long atSeconds) {
            this.radiusKm = radiusKm;
            this.drivers = drivers;
            this.atSeconds = atSeconds;
        }
    }
}
