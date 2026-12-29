package com.example.platform.modules.inventory.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

public interface StockWriter {
    record Product(String name, String supplier, int unitPriceCents, boolean active, long version) {}

    @Select("""
            SELECT name, supplier, unit_price_cents, active, version FROM inventory_item
            WHERE sku = #{sku} FOR UPDATE
            """)
    Product lock(String sku);

    @Update("""
            UPDATE inventory_item
            SET on_hand = on_hand + #{arrived}, in_transit = in_transit + #{transit}, version = version + 1
            WHERE sku = #{sku} AND in_transit + #{transit} >= 0
              AND on_hand + in_transit + #{transit} + #{arrived} <= 2147483647
            """)
    int change(String sku, int arrived, int transit);

    @Insert("""
            INSERT INTO inventory_record (order_no, sku, action, quantity, occurred_at)
            VALUES (#{orderNo}, #{sku}, #{action}, #{qty}, UTC_TIMESTAMP(3))
            """)
    void record(String orderNo, String sku, String action, int qty);
}
