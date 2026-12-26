package com.example.platform.modules.productdemo.web.admin.dto.response;

import com.example.platform.modules.productdemo.domain.Product;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "DemoProductResponse")
public record ProductResponse(String sku, String name, int priceCents) {
    public static ProductResponse from(Product product) {
        return new ProductResponse(product.sku(), product.name(), product.priceCents());
    }
}
