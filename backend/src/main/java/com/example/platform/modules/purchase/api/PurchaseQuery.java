package com.example.platform.modules.purchase.api;

import com.example.platform.common.Actor;
import com.example.platform.common.PageResult;
import java.time.Instant;
import java.util.List;

public interface PurchaseQuery {
    record Filter(String orderNo, String supplier, String status, String sku) {}
    record OrderLine(String sku, String name, int quantity, String unitPriceCents, String subtotalCents) {}
    record Summary(String orderNo, String supplier, String status, Instant createdAt, long totalQty, String totalCents) {}
    record Detail(String orderNo, String supplier, String status, Instant createdAt, long totalQty, String totalCents,
                  String remark, Instant finishedAt, List<OrderLine> items) {}

    PageResult<Summary> search(Actor actor, Filter filter, long page, int size);
    Detail detail(Actor actor, String orderNo);
}
