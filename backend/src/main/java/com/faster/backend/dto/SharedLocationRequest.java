package com.faster.backend.dto;

/** The place shared from the public tracking page, with the key of the link. */
public record SharedLocationRequest(Double lat, Double lng, String key) {
}
