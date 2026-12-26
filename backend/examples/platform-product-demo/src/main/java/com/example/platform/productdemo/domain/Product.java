package com.example.platform.productdemo.domain;

import java.util.regex.Pattern;

public record Product(String sku, String name, int priceCents) {
    public static final String SKU_PATTERN = "^[A-Za-z0-9_-]{1,32}$";
    private static final Pattern SKU = Pattern.compile(SKU_PATTERN);

    public Product {
        requireSku(sku);
        name = name == null ? "" : name.strip();
        if (name.isEmpty() || name.codePointCount(0, name.length()) > 100
                || name.codePoints().anyMatch(cp -> Character.isISOControl(cp)
                        || Character.getType(cp) == Character.SURROGATE)) {
            throw new Invalid("商品名称须为 1 至 100 个字符，不能包含控制字符");
        }
        if (priceCents < 0) {
            throw new Invalid("价格不能为负数");
        }
    }

    public static void requireSku(String sku) {
        if (sku == null || !SKU.matcher(sku).matches()) {
            throw new Invalid("商品编码须为 1 至 32 个英文字母、数字、下划线或连字符");
        }
    }

    public static final class Invalid extends IllegalArgumentException {
        public Invalid(String message) {
            super(message);
        }
    }
}
