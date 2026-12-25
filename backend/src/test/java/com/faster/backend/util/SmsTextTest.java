package com.faster.backend.util;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SmsTextTest {

    @Test
    void replacesWhatWouldMakeTheMessageExpensive() {
        assertThat(SmsText.clean("Joe\u2019s \u201CBest\u201D caf\u00E9 \u2013 \u0110ana\u2026"))
                .isEqualTo("Joe's \"Best\" caf\u00E9 - ana...");
        assertThat(SmsText.clean("\uD83D\uDCE2 Hello\u00A0\u0661\u0662 Ho\u00EEr\u0113")).isEqualTo("Hello 12 Hoire");
        assertThat(SmsText.clean("\u0634\u0627\u0631\u0639 \u0627\u0644\u062D\u0645\u0631\u0627")).isEmpty();
        assertThat(SmsText.clean(null)).isEmpty();
    }

    @Test
    void leavesOutAPartThatCannotBeRead() {
        assertThat(SmsText.part("\u0634\u0627\u0631\u0639 \u0627\u0644\u062D\u0645\u0631\u0627 12, B", 40)).isEmpty();
        assertThat(SmsText.part("Hamra, Beirut", 40)).isEqualTo("Hamra, Beirut");
        assertThat(SmsText.part("A very long address, Beirut", 11)).isEqualTo("A very long");
        assertThat(SmsText.part("", 40)).isEmpty();
    }

    @Test
    void knowsWhenWordsWouldBeLost() {
        assertThat(SmsText.losesWords("\u0645\u0631\u062D\u0628\u0627")).isTrue();
        assertThat(SmsText.losesWords("Sale today \uD83C\uDF89 caf\u00E9 \u2013 50%")).isFalse();
    }

    @Test
    void countsPaidParts() {
        assertThat(SmsText.parts("a".repeat(160))).isEqualTo(1);
        assertThat(SmsText.parts("a".repeat(161))).isEqualTo(2);
        assertThat(SmsText.parts("a".repeat(306))).isEqualTo(2);
        assertThat(SmsText.parts("a".repeat(307))).isEqualTo(3);
        // These need two places each.
        assertThat(SmsText.parts("a".repeat(159) + "[")).isEqualTo(2);
        assertThat(SmsText.parts("\u0645".repeat(71))).isEqualTo(2);
    }
}
