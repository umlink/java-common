package com.example.platform.modules.transactiondemo.service;

import com.example.platform.modules.transactiondemo.domain.Buyer;
import com.example.platform.modules.transactiondemo.domain.Order;
import com.example.platform.modules.transactiondemo.domain.OrderIntent;
import com.example.platform.modules.transactiondemo.mapper.InventoryMapper;
import com.example.platform.modules.transactiondemo.mapper.OrderMapper;
import java.util.UUID;
import org.springframework.transaction.annotation.Transactional;

@Transactional
public class OrderService {
    private final OrderMapper orders;
    private final InventoryMapper inventory;

    public OrderService(OrderMapper orders, InventoryMapper inventory) {
        this.orders = orders;
        this.inventory = inventory;
    }

    public String place(Buyer buyer, OrderIntent intent) {
        // The order itself claims the key. A replay must never reserve stock again, even after cancellation.
        String id = UUID.randomUUID().toString();
        orders.insertOrKeep(id, buyer, intent, Order.Status.PLACED);
        Order order = orders.findCreation(buyer, intent.key());
        if (order == null) {
            throw new IllegalStateException("Missing order after insert");
        }
        if (!order.matches(intent)) {
            throw new KeyReused();
        }
        if (!id.equals(order.id())) {
            return order.id();
        }
        int reserved = inventory.reserve(intent.sku(), intent.quantity());
        if (reserved != 1) {
            throw new InsufficientStock();
        }
        return id;
    }

    public void cancel(Buyer buyer, String id) {
        finish(buyer, id, Order.Status.CANCELLED);
    }

    public void complete(Buyer buyer, String id) {
        finish(buyer, id, Order.Status.COMPLETED);
    }

    private void finish(Buyer buyer, String id, Order.Status target) {
        Order order = orders.lockOwned(buyer, id);
        if (order == null) {
            throw new NotFound();
        }
        if (!order.needsTransitionTo(target)) {
            return;
        }
        int changed = orders.finish(id, order.status(), target);
        if (changed != 1) {
            throw new IllegalStateException("Locked order changed unexpectedly");
        }
        if (target == Order.Status.CANCELLED) {
            int released = inventory.release(order.sku(), order.quantity());
            if (released != 1) {
                throw new IllegalStateException("Missing inventory for reserved order");
            }
        }
    }

    public static final class KeyReused extends RuntimeException {}
    public static final class InsufficientStock extends RuntimeException {}
    public static final class NotFound extends RuntimeException {}
}
