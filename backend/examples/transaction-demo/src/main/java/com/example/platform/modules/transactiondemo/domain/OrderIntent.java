package com.example.platform.modules.transactiondemo.domain;

import java.util.regex.Pattern;

public record OrderIntent(String key, String sku, int quantity) {
    public static final String KEY_PATTERN = "^[a-zA-Z0-9._:-]{1,100}$";
    public static final String SKU_PATTERN = "^[a-zA-Z0-9_-]{1,32}$";
    private static final Pattern KEY = Pattern.compile(KEY_PATTERN);
    private static final Pattern SKU = Pattern.compile(SKU_PATTERN);

    public OrderIntent {
        if (key == null || !KEY.matcher(key).matches()) {
            throw new Invalid("Idempotency-Key 应为 1 至 100 个字母、数字或 ._:-");
        }
        if (sku == null || !SKU.matcher(sku).matches()) {
            throw new Invalid("商品编码须为 1 至 32 个英文字母、数字、下划线或连字符");
        }
        if (quantity <= 0) {
            throw new Invalid("下单数量必须为正整数");
        }
    }

    public static final class Invalid extends IllegalArgumentException {
        public Invalid(String message) {
            super(message);
        }
    }
}
