package com.example.platform.admin.productdemo.dto.response;

import com.example.platform.productdemo.domain.Product;

public record ProductResponse(String sku, String name, int priceCents) {
    public static ProductResponse from(Product product) {
        return new ProductResponse(product.sku(), product.name(), product.priceCents());
    }
}
