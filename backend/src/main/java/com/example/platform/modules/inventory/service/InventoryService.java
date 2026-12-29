package com.example.platform.modules.inventory.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.example.platform.common.PageResult;
import com.example.platform.common.UseCaseException;
import com.example.platform.modules.inventory.api.InventoryQuery;
import com.example.platform.modules.inventory.mapper.StockMapper;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.stream.Collectors;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("procurement")
@Transactional(readOnly = true)
public class InventoryService implements InventoryQuery {
    private final StockMapper stock;

    public InventoryService(StockMapper stock) {
        this.stock = stock;
    }

    @Override
    public Overview overview(Filter filter) {
        var categories = new LinkedHashMap<String, Long>();
        var states = new EnumMap<Status, Long>(Status.class);
        for (var row : stock.counts(filter)) {
            categories.merge(row.category(), row.amount(), Long::sum);
            states.merge(row.status(), row.amount(), Long::sum);
        }
        long out = states.getOrDefault(Status.OUT, 0L);
        long low = states.getOrDefault(Status.LOW, 0L);
        long normal = states.getOrDefault(Status.NORMAL, 0L);
        return new Overview(out + low + normal, out, low, normal, categories);
    }

    @Override
    public PageResult<Item> search(Filter filter, long page, int size) {
        PageResult.check(page, size);
        var paging = new Page<Item>(page, size);
        var rows = stock.search(paging, filter);
        return new PageResult<>(page, size, rows, paging.getTotal());
    }

    @Override
    public Item detail(String sku) {
        var item = stock.detail(sku);
        if (item == null) {
            throw new UseCaseException(UseCaseException.Reason.MISSING, "未找到在用商品");
        }
        return item;
    }

    @Override
    public Plan plan(Filter filter) {
        var rows = stock.plan(filter);
        if (rows.size() > 100) {
            throw new UseCaseException(UseCaseException.Reason.INVALID, "补货商品超过 100 种，请缩小范围");
        }
        var suppliers = rows.stream().collect(Collectors.groupingBy(Item::supplier, LinkedHashMap::new, Collectors.toList()));
        var groups = new ArrayList<Group>();
        BigInteger total = BigInteger.ZERO;
        for (var pair : suppliers.entrySet()) {
            var subtotal = pair.getValue().stream()
                    .map(item -> new BigInteger(item.unitPriceCents()).multiply(BigInteger.valueOf(item.suggestedQty())))
                    .reduce(BigInteger.ZERO, BigInteger::add);
            groups.add(new Group(pair.getKey(), pair.getValue(), subtotal.toString()));
            total = total.add(subtotal);
        }
        return new Plan(groups, total.toString());
    }
}
