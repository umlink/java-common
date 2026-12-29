package com.example.platform.modules.inventory.api;

import com.example.platform.common.PageResult;
import java.util.List;
import java.util.Map;

public interface InventoryQuery {
    enum Status { OUT, LOW, NORMAL, ALERT }

    record Filter(String keyword, String category, Status status, Boolean hasTransit, Boolean needsReplenishment,
                  List<String> skus) {}
    record Overview(long total, long out, long low, long normal, Map<String, Long> categories) {}
    record Item(String sku, String name, String category, String supplier, String unitPriceCents,
                int onHand, int inTransit, int safetyQty, int targetQty, long version, Status status,
                int shortage, int suggestedQty) {
        public int getExpectedQty() {
            return onHand + inTransit;
        }
    }
    record Group(String supplier, List<Item> items, String subtotalCents) {}
    record Plan(List<Group> groups, String totalCents) {}

    Overview overview(Filter filter);
    PageResult<Item> search(Filter filter, long page, int size);
    Item detail(String sku);
    Plan plan(Filter filter);
}
