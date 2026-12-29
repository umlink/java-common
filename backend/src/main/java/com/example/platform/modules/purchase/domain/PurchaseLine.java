package com.example.platform.modules.purchase.domain;

public record PurchaseLine(String orderNo, String sku, String name, int quantity, int unitPriceCents,
                           long confirmedVersion) {
    public long subtotalCents() {
        return (long) unitPriceCents * quantity;
    }
}
