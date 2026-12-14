package com.example.platform.modules.productdemo.web.admin.dto.response;

import com.example.platform.modules.productdemo.domain.Product;

public record ProductResponse(String sku, String name, int priceCents) {
    public static ProductResponse from(Product product) {
        return new ProductResponse(product.sku(), product.name(), product.priceCents());
    }
}
