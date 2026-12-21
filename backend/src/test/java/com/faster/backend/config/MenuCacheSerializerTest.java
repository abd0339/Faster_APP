package com.faster.backend.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.faster.backend.dto.PublicMenuDTO;

class MenuCacheSerializerTest {

    @Test
    void aCachedMenuComesBackAsMenuObjectsWithItsItems() {
        var item = PublicMenuDTO.ItemDTO.builder().id(5L).name("Zaatar Manousheh")
                .price(new BigDecimal("1.50")).isAvailable(true).isSnoozed(false).build();
        var menu = List.of(PublicMenuDTO.CategoryDTO.builder().id(1L).name("Manakish")
                .displayOrder(0).items(List.of(item)).build());

        var serializer = RedisConfig.menuSerializer();
        List<PublicMenuDTO.CategoryDTO> back = serializer.deserialize(serializer.serialize(menu));

        assertInstanceOf(PublicMenuDTO.CategoryDTO.class, back.get(0));
        assertEquals("Manakish", back.get(0).getName());
        assertInstanceOf(PublicMenuDTO.ItemDTO.class, back.get(0).getItems().get(0));
        assertEquals("Zaatar Manousheh", back.get(0).getItems().get(0).getName());
        assertEquals(0, new BigDecimal("1.50").compareTo(back.get(0).getItems().get(0).getPrice()));
    }

    @Test
    void anOldEntryWithExtraFieldsStillReads() {
        var serializer = RedisConfig.menuSerializer();
        byte[] old = "[{\"id\":1,\"name\":\"Drinks\",\"isActive\":true,\"createdAt\":\"2026-12-01T10:00:00\"}]".getBytes();
        assertEquals("Drinks", serializer.deserialize(old).get(0).getName());
    }
}
