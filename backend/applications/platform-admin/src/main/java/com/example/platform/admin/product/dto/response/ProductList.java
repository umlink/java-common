package com.example.platform.admin.product.dto.response;

import java.util.List;

public record ProductList(int page, int size, List<ProductResponse> records, long total) {
    public ProductList {
        records = List.copyOf(records);
    }
}
