package com.faster.backend.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.json.JsonTest;

import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.validation.Validation;
import jakarta.validation.Validator;

@JsonTest
class RequestLimitsTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Autowired
    private ObjectMapper json;

    private static OrderItemLineRequest line(Integer quantity) {
        OrderItemLineRequest line = new OrderItemLineRequest();
        line.setItemId(3L);
        line.setQuantity(quantity);
        return line;
    }

    private boolean accepted(List<OrderItemLineRequest> lines) {
        OrderRequest order = new OrderRequest();
        order.setItems(lines);
        return validator.validate(order).isEmpty();
    }

    @Test
    void anOrderLineHasBetweenOneAndAHundredPieces() {
        assertThat(accepted(List.of(line(1), line(100)))).isTrue();
        for (Integer quantity : new Integer[] { null, 0, -1, 101, 2_000_000 }) {
            assertThat(accepted(List.of(line(quantity)))).as("%s pieces", quantity).isFalse();
        }
    }

    @Test
    void anOrderHasNoEmptyLineAndAtMostFiftyLines() {
        assertThat(accepted(Collections.singletonList(null))).isFalse();
        assertThat(accepted(Collections.nCopies(50, line(1)))).isTrue();
        assertThat(accepted(Collections.nCopies(51, line(1)))).isFalse();
    }

    @Test
    void anItemPriceHasALimit() {
        ItemRequest item = new ItemRequest();
        item.setName("Cake");
        item.setCategoryId(1L);
        item.setPrice(new BigDecimal("50000"));
        assertThat(validator.validate(item)).isEmpty();
        item.setPrice(new BigDecimal("50000.01"));
        assertThat(validator.validate(item)).hasSize(1);
    }

    // One and a half pieces used to become one.
    @Test
    void halfPiecesAreRefused() throws Exception {
        assertThat(json.readValue("{\"quantity\": 2}", OrderItemLineRequest.class).getQuantity())
                .isEqualTo(2);
        assertThatThrownBy(() -> json.readValue("{\"quantity\": 1.5}", OrderItemLineRequest.class))
                .hasMessageContaining("quantity");
    }
}
