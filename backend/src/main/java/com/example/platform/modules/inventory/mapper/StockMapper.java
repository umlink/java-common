package com.example.platform.modules.inventory.mapper;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.example.platform.modules.inventory.api.InventoryQuery.Filter;
import com.example.platform.modules.inventory.api.InventoryQuery.Item;
import com.example.platform.modules.inventory.api.InventoryQuery.Status;
import java.util.List;
import org.apache.ibatis.annotations.Param;

public interface StockMapper {
    record Count(String category, Status status, long amount) {}

    List<Count> counts(@Param("filter") Filter filter);
    List<Item> search(IPage<Item> page, @Param("filter") Filter filter);
    List<Item> plan(@Param("filter") Filter filter);
    Item detail(String sku);
}
