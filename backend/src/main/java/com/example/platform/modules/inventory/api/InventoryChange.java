package com.example.platform.modules.inventory.api;

import java.util.List;

/** Only purchase writes use this contract. All calls join the caller's transaction. */
public interface InventoryChange {
    record Selection(String sku, int quantity, long version) {}
    record Snapshot(String sku, String name, int quantity, int unitPriceCents, long confirmedVersion) {}
    record Delivery(String sku, int quantity) {}

    List<Snapshot> order(String orderNo, String supplier, List<Selection> items);
    void receive(String orderNo, List<Delivery> items);
    void cancel(String orderNo, List<Delivery> items);
}
