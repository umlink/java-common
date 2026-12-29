package com.example.platform.modules.purchase.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.example.platform.common.Actor;
import com.example.platform.common.PageResult;
import com.example.platform.common.UseCaseException;
import com.example.platform.modules.purchase.api.PurchaseQuery;
import com.example.platform.modules.purchase.domain.PurchaseLine;
import com.example.platform.modules.purchase.domain.PurchaseOrder;
import com.example.platform.modules.purchase.mapper.PurchaseMapper;
import java.math.BigInteger;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("procurement")
@Transactional(readOnly = true)
public class PurchaseReader implements PurchaseQuery {
    private final PurchaseMapper orders;

    public PurchaseReader(PurchaseMapper orders) {
        this.orders = orders;
    }

    @Override
    public PageResult<Summary> search(Actor actor, Filter filter, long page, int size) {
        PageResult.check(page, size);
        if (filter.status() != null && Arrays.stream(PurchaseOrder.Status.values())
                .noneMatch(status -> status.name().equals(filter.status()))) {
            throw new UseCaseException(UseCaseException.Reason.INVALID, "未知采购状态");
        }
        var paging = new Page<PurchaseOrder>(page, size);
        var headers = orders.search(paging, actor, filter);
        if (headers.isEmpty()) {
            return new PageResult<>(page, size, List.of(), paging.getTotal());
        }
        var ids = headers.stream().map(PurchaseOrder::orderNo).toList();
        var lines = orders.items(ids).stream().collect(Collectors.groupingBy(PurchaseLine::orderNo));
        var records = headers.stream().map(h -> summary(h, lines.get(h.orderNo()))).toList();
        return new PageResult<>(page, size, records, paging.getTotal());
    }

    @Override
    public Detail detail(Actor actor, String orderNo) {
        var order = orders.find(actor, orderNo, false);
        if (order == null) {
            throw new UseCaseException(UseCaseException.Reason.MISSING, "未找到采购单");
        }
        var items = orders.items(List.of(order.orderNo()));
        var total = summary(order, items);
        var lines = items.stream().map(i -> new OrderLine(i.sku(), i.name(), i.quantity(),
                Integer.toString(i.unitPriceCents()), Long.toString(i.subtotalCents()))).toList();
        return new Detail(total.orderNo(), total.supplier(), total.status(), total.createdAt(),
                total.totalQty(), total.totalCents(), order.remark(), order.finishedAt(), lines);
    }

    private static Summary summary(PurchaseOrder order, List<PurchaseLine> lines) {
        long quantity = 0;
        BigInteger total = BigInteger.ZERO;
        for (var line : lines) {
            quantity += line.quantity();
            total = total.add(BigInteger.valueOf(line.subtotalCents()));
        }
        return new Summary(order.orderNo(), order.supplier(), order.status().name(), order.createdAt(), quantity, total.toString());
    }
}
