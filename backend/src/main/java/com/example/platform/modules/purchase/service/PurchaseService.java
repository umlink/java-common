package com.example.platform.modules.purchase.service;

import com.example.platform.common.Actor;
import com.example.platform.common.UseCaseException;
import com.example.platform.modules.inventory.api.InventoryChange;
import com.example.platform.modules.inventory.api.InventoryChange.Delivery;
import com.example.platform.modules.inventory.api.InventoryChange.Selection;
import com.example.platform.modules.purchase.domain.PurchaseLine;
import com.example.platform.modules.purchase.domain.PurchaseOrder;
import com.example.platform.modules.purchase.domain.PurchaseOrder.Status;
import com.example.platform.modules.purchase.mapper.PurchaseMapper;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.example.platform.common.UseCaseException.Reason.CONFLICT;
import static com.example.platform.common.UseCaseException.Reason.INVALID;
import static com.example.platform.common.UseCaseException.Reason.MISSING;
import static com.example.platform.common.UseCaseException.Reason.REUSED_KEY;

@Service
@Profile("procurement")
@Transactional
public class PurchaseService {
    private final PurchaseMapper orders;
    private final InventoryChange inventory;

    public PurchaseService(PurchaseMapper orders, InventoryChange inventory) {
        this.orders = orders;
        this.inventory = inventory;
    }

    public record Intent(String supplier, String remark, List<Selection> lines) {
        public Intent {
            if (supplier == null || supplier.isBlank() || supplier.length() > 100 || lines.isEmpty() || lines.size() > 100) {
                throw new UseCaseException(INVALID, "请选择一个供应商及 1 至 100 种商品");
            }
            remark = remark == null || remark.isBlank() ? null : remark.strip();
            if (remark != null && remark.length() > 255) {
                throw new UseCaseException(INVALID, "备注最多 255 字");
            }
            lines = lines.stream().sorted(Comparator.comparing(Selection::sku)).toList();
            if (lines.stream().map(Selection::sku).distinct().count() != lines.size()) {
                throw new UseCaseException(INVALID, "同一采购单不能重复选择商品");
            }
        }

        boolean matches(PurchaseOrder order, List<PurchaseLine> original) {
            return supplier.equals(order.supplier()) && Objects.equals(remark, order.remark())
                    && lines.equals(original.stream()
                        .map(i -> new Selection(i.sku(), i.quantity(), i.confirmedVersion())).toList());
        }
    }

    public String create(Actor actor, UUID key, Intent intent) {
        String orderNo = UUID.randomUUID().toString();
        orders.claim(actor, orderNo, key.toString(), intent.supplier(), intent.remark());
        var claimed = orders.lockedCreation(actor, key.toString());
        // A successful first submission already changed the inventory versions.
        if (!orderNo.equals(claimed.orderNo())) {
            if (!intent.matches(claimed, orders.items(List.of(claimed.orderNo())))) {
                throw new UseCaseException(REUSED_KEY, "同一提交标识不能用于不同采购内容");
            }
            return claimed.orderNo();
        }
        var snapshots = inventory.order(orderNo, intent.supplier(), intent.lines());
        orders.insertItems(snapshots.stream().map(i -> new PurchaseLine(orderNo, i.sku(), i.name(),
                i.quantity(), i.unitPriceCents(), i.confirmedVersion())).toList());
        return orderNo;
    }

    public Status receive(Actor actor, String orderNo) {
        return finish(actor, orderNo, Status.RECEIVED);
    }

    public Status cancel(Actor actor, String orderNo) {
        return finish(actor, orderNo, Status.CANCELLED);
    }

    private Status finish(Actor actor, String orderNo, Status target) {
        var order = orders.find(actor, orderNo, true);
        if (order == null) {
            throw new UseCaseException(MISSING, "未找到采购单");
        }
        return switch (order.transitionTo(target)) {
            case REPLAY -> target;
            case CONFLICT -> throw new UseCaseException(CONFLICT, "采购单已处理，请查看最新状态");
            case APPLY -> {
                var items = orders.items(List.of(orderNo)).stream()
                        .map(i -> new Delivery(i.sku(), i.quantity())).toList();
                if (orders.finish(orderNo, target) != 1) {
                    throw new IllegalStateException("Locked order did not transition: " + orderNo);
                }
                if (target == Status.RECEIVED) {
                    inventory.receive(orderNo, items);
                } else {
                    inventory.cancel(orderNo, items);
                }
                yield target;
            }
        };
    }
}
