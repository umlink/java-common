package com.example.platform.modules.productdemo.web.admin.dto.request;

import com.example.platform.modules.productdemo.domain.Product;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;

@Schema(name = "DemoProductRequest")
public record ProductRequest(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "去除首尾空白后 1 至 100 个字符")
        String name,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, types = {"integer"}, minimum = "0",
                maximum = "2147483647", description = "价格，单位为分")
        BigDecimal priceCents) {

    public Product toProduct(String sku) {
        if (priceCents == null) {
            throw new Product.Invalid("请填写价格");
        }
        try {
            return new Product(sku, name, priceCents.intValueExact());
        } catch (ArithmeticException ex) {
            throw new Product.Invalid("价格须为整数分，最大值为 2147483647");
        }
    }
}
