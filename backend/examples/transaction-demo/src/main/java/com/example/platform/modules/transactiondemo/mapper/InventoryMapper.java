package com.example.platform.modules.transactiondemo.mapper;

import org.apache.ibatis.annotations.Param;

public interface InventoryMapper {
    int reserve(@Param("sku") String sku, @Param("quantity") int quantity);

    int release(@Param("sku") String sku, @Param("quantity") int quantity);
}
