package com.faster.backend.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.faster.backend.exception.BusinessException;

class PhoneNumbersTest {

    // One number was registered four times, once per spelling.
    @ParameterizedTest
    @ValueSource(strings = { "+96171234567", "96171234567", "+961071234567", "0096171234567",
            "071234567", "71234567", " +961 71 234 567 ", "+961-71-234.567", "(+961) 71/234567",
            "٠٧١٢٣٤٥٦٧" })
    void everySpellingIsOneNumber(String spelling) {
        assertThat(PhoneNumbers.normalize(spelling)).isEqualTo("+96171234567");
    }

    @ParameterizedTest
    @CsvSource({ "03123456, +9613123456", "+9613123456, +9613123456", "01 234 567, +9611234567",
            "+33612345678, +33612345678", "33612345678, +33612345678", "0033612345678, +33612345678" })
    void shortLebaneseAndForeignNumbers(String spelling, String number) {
        assertThat(PhoneNumbers.normalize(spelling)).isEqualTo(number);
    }

    @ParameterizedTest
    @ValueSource(strings = { "", " ", "abc", "12", "7055", "+961961705553", "+96196171234", "+9617055", "71234567x",
            "+", "+0123456789", "+1234567890123456", "deleted-12" })
    void anythingElseIsRefused(String phone) {
        assertThat(PhoneNumbers.parse(phone)).isEmpty();
        assertThatThrownBy(() -> PhoneNumbers.normalize(phone))
                .isInstanceOf(BusinessException.class).hasMessageContaining("phone number");
    }

    @Test
    void missingIsRefused() {
        assertThat(PhoneNumbers.parse(null)).isEmpty();
    }

    @Test
    void comparesNumbersNotSpellings() {
        assertThat(PhoneNumbers.same("071234567", "+96171234567")).isTrue();
        assertThat(PhoneNumbers.same("+96171234567", "+96171234568")).isFalse();
        assertThat(PhoneNumbers.same(null, null)).isFalse();
    }
}
