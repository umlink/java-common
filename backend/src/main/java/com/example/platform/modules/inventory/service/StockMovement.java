package com.example.platform.modules.inventory.service;

import com.example.platform.common.UseCaseException;
import com.example.platform.modules.inventory.api.InventoryChange;
import com.example.platform.modules.inventory.mapper.StockWriter;
import java.util.ArrayList;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("procurement")
@Transactional(propagation = Propagation.MANDATORY)
public class StockMovement implements InventoryChange {
    private final StockWriter stock;

    public StockMovement(StockWriter stock) {
        this.stock = stock;
    }

    @Override
    public List<Snapshot> order(String orderNo, String supplier, List<Selection> items) {
        var snapshots = new ArrayList<Snapshot>();
        // Purchase commands and persisted lines both arrive in SKU order.
        for (var item : items) {
            var current = stock.lock(item.sku());
            if (current == null || !current.active() || current.version() != item.version()
                    || !current.supplier().equals(supplier)) {
                throw new UseCaseException(UseCaseException.Reason.CONFLICT, "商品或库存已更新，请重新核对采购计划");
            }
            if (stock.change(item.sku(), 0, item.quantity()) != 1) {
                throw new UseCaseException(UseCaseException.Reason.CONFLICT, "预计库存超过上限");
            }
            stock.record(orderNo, item.sku(), "ORDERED", item.quantity());
            snapshots.add(new Snapshot(item.sku(), current.name(), item.quantity(),
                    current.unitPriceCents(), current.version()));
        }
        return snapshots;
    }

    @Override
    public void receive(String orderNo, List<Delivery> items) {
        finish(orderNo, items, true);
    }

    @Override
    public void cancel(String orderNo, List<Delivery> items) {
        finish(orderNo, items, false);
    }

    private void finish(String orderNo, List<Delivery> items, boolean received) {
        for (var item : items) {
            int arrived = received ? item.quantity() : 0;
            if (stock.change(item.sku(), arrived, -item.quantity()) != 1) {
                throw new IllegalStateException("Inconsistent transit quantity for " + orderNo + " / " + item.sku());
            }
            stock.record(orderNo, item.sku(), received ? "RECEIVED" : "CANCELLED", item.quantity());
        }
    }
}
