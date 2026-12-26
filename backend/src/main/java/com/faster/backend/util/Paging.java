package com.faster.backend.util;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

/**
 * Long lists are read newest first in parts: "limit" rows whose id is below
 * "before". An id stays the same when new rows arrive, a page number does not.
 */
public final class Paging {

    /** "before" of the first part, as a default for request parameters. */
    public static final String FROM_THE_NEWEST = "9223372036854775807";

    /** Apps from before 2027 do not ask in parts. */
    public static final String LIMIT_OF_OLD_APPS = "500";

    private static final int MAX = 500;

    private Paging() {
    }

    public static Pageable of(int limit) {
        return PageRequest.of(0, Math.max(1, Math.min(limit, MAX)));
    }
}
