package com.example.platform.modules.transactiondemo.web.admin.dto.request;

import com.example.platform.modules.transactiondemo.domain.OrderIntent;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;

@Schema(name = "DemoPlaceOrderRequest")
public record PlaceOrderRequest(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, pattern = OrderIntent.SKU_PATTERN) String sku,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, types = {"integer"}, minimum = "1", maximum = "2147483647")
        BigDecimal quantity) {

    public OrderIntent toIntent(String key) {
        if (quantity == null) {
            throw new OrderIntent.Invalid("请填写下单数量");
        }
        try {
            return new OrderIntent(key, sku, quantity.intValueExact());
        } catch (ArithmeticException ex) {
            throw new OrderIntent.Invalid("下单数量必须为正整数，最大值为 2147483647");
        }
    }
}
