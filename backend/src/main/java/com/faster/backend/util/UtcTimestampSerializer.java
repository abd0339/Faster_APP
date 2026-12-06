package com.faster.backend.util;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.SerializerProvider;

import java.io.IOException;
import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * Writes a server-generated timestamp as a UTC instant ("...Z"). Without an
 * offset, clients read it as their own local time and miscompute its age.
 * Opt-in per field: offer dates are wall-clock times typed by the merchant
 * and must not be shifted.
 */
public class UtcTimestampSerializer extends JsonSerializer<LocalDateTime> {

    @Override
    public void serialize(LocalDateTime value, JsonGenerator gen,
            SerializerProvider serializers) throws IOException {
        gen.writeString(format(value));
    }

    /** Same format, for responses built by hand. */
    public static String format(LocalDateTime value) {
        return value == null
                ? null
                : value.atZone(ZoneId.systemDefault()).toInstant().toString();
    }
}
