package com.faster.backend.entity;

/** What a customer can say about a driver with one tap. */
public enum DriverTag {
    FRIENDLY(true),
    CAREFUL(true),
    ON_TIME(true),
    CLEAR(true),

    NOT_FRIENDLY(false),
    NOT_CAREFUL(false),
    LATE(false),
    HARD_TO_REACH(false),
    WRONG_AMOUNT(false);

    private final boolean compliment;

    DriverTag(boolean compliment) {
        this.compliment = compliment;
    }

    public boolean isCompliment() {
        return compliment;
    }
}
