package com.example.platform.productdemo.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ProductTest {
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"a/b", "a b", "a.b", "商品", "123456789012345678901234567890123"})
    void rejectsInvalidSku(String sku) {
        assertThrows(Product.Invalid.class, () -> new Product(sku, "商品", 1));
    }

    @Test
    void validatesNormalizedNameAndIntegerPrice() {
        String name = "📕".repeat(100);
        assertEquals(name, new Product("Book_1", " " + name + " ", 0).name());
        assertThrows(Product.Invalid.class, () -> new Product("A", name + "X", 0));
        assertThrows(Product.Invalid.class, () -> new Product("A", "  ", 0));
        assertThrows(Product.Invalid.class, () -> new Product("A", "A\nB", 0));
        assertThrows(Product.Invalid.class, () -> new Product("A", "书", -1));
    }

    @ParameterizedTest
    @ValueSource(strings = {"A\ud800", "\udc00B"})
    void rejectsUnpairedSurrogates(String name) {
        assertThrows(Product.Invalid.class, () -> new Product("A", name, 1));
    }
}
