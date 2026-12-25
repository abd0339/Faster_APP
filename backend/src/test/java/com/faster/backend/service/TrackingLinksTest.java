package com.faster.backend.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TrackingLinksTest {

    private static final String SECRET = "test-secret-test-secret-test-secret";
    private final TrackingLinks links = new TrackingLinks(SECRET, "https://example.test");

    @Test
    void theLinkCarriesAKeyThatOpensThisOrderOnly() {
        String url = links.urlFor("FST-AAAA");
        assertThat(url).matches("https://example\\.test/tracking/public/FST-AAAA\\?k=[2-9A-Z]{10}");

        String key = url.substring(url.indexOf('=') + 1);
        assertThat(links.isKeyFor("FST-AAAA", key)).isTrue();
        assertThat(links.isKeyFor("FST-BBBB", key)).isFalse();
    }

    @Test
    void aMissingOrGuessedKeyIsRefused() {
        assertThat(links.isKeyFor("FST-AAAA", null)).isFalse();
        assertThat(links.isKeyFor("FST-AAAA", "")).isFalse();
        assertThat(links.isKeyFor("FST-AAAA", "FST-AAAA")).isFalse();
    }

    @Test
    void theKeyNeedsTheServerSecret() {
        TrackingLinks other = new TrackingLinks("another-secret-another-secret-1234", "x");
        assertThat(links.isKeyFor("FST-AAAA", other.keyFor("FST-AAAA"))).isFalse();
    }
}
