package com.example.platform.modules.productdemo.service;

import com.example.platform.modules.productdemo.domain.Product;
import com.example.platform.modules.productdemo.domain.ProductOwner;
import com.example.platform.modules.productdemo.mapper.ProductMapper;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ProductServiceTest {
    private final Product product = new Product("A", "Book", 100);

    @Test
    void zeroUpdatedRowsRequireTheRequestedValuesToBePresent() {
        var owner = new ProductOwner("issuer", "user");
        var mapper = mock(ProductMapper.class);
        var service = new ProductService(mapper);
        when(mapper.update(owner, product)).thenReturn(0);
        assertThrows(ProductService.NotFound.class, () -> service.update(owner, product));

        when(mapper.findCurrent(owner, "A")).thenReturn(new Product("A", "Other", 200));
        assertThrows(ProductService.NotFound.class, () -> service.update(owner, product));

        when(mapper.findCurrent(owner, "A")).thenReturn(product);
        assertDoesNotThrow(() -> service.update(owner, product));
    }

    @Test
    void pageOwnsAnImmutableSnapshot() {
        var records = new ArrayList<>(List.of(product));
        var page = new ProductService.ProductPage(records, 1);
        records.clear();
        assertEquals(List.of(product), page.records());
        assertThrows(UnsupportedOperationException.class, () -> page.records().clear());
    }
}
