package com.example.platform.modules.productdemo.web.admin.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(name = "DemoProductList")
public record ProductList(int page, int size, List<ProductResponse> records, long total) {
    public ProductList {
        records = List.copyOf(records);
    }
}
