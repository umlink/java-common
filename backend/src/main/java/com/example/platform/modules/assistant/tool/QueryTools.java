package com.example.platform.modules.assistant.tool;

import com.example.platform.modules.inventory.api.InventoryQuery;
import com.example.platform.modules.inventory.api.InventoryQuery.Filter;
import com.example.platform.modules.inventory.api.InventoryQuery.Status;
import com.example.platform.modules.purchase.api.PurchaseQuery;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("procurement")
public class QueryTools {
    private final InventoryQuery inventory;

    private final PurchaseQuery purchases;

    public QueryTools(InventoryQuery inventory, PurchaseQuery purchases) {
        this.inventory = inventory;
        this.purchases = purchases;
    }

    public record Criteria(
            @ToolParam(required = false, description = "商品名片段或 SKU") String keyword,
            @ToolParam(required = false, description = "商品分类，如电脑配件") String category,
            @ToolParam(required = false, description = "OUT 缺货，LOW 低库存，ALERT 全部预警含缺货，NORMAL 正常") Status status,
            @ToolParam(required = false, description = "false 排除所有在途商品") Boolean hasTransit,
            @ToolParam(required = false, description = "true 排除在途已经足够的商品") Boolean needsReplenishment) {
        Filter filter() {
            return new Filter(keyword, category, status, hasTransit, needsReplenishment, null);
        }
    }

    @Tool(description = "统计库存概况和分类分布。不限范围传空 filter 对象。")
    public TurnData.Data getInventoryOverview(Criteria filter, ToolContext context) {
        return TurnData.from(context).query("overview", filter, () -> inventory.overview(filter.filter()));
    }

    @Tool(description = "按筛选条件查询库存列表，按安全缺口降序。不限范围传空 filter 对象。")
    public TurnData.Data searchInventory(Criteria filter, @ToolParam(required = false) Integer page, ToolContext context) {
        return TurnData.from(context).query("items", filter, () -> inventory.search(filter.filter(), page == null ? 1 : page, 20));
    }

    @Tool(description = "根据精确 SKU 查询商品详情及最新库存，采购指定商品前调用")
    public TurnData.Data getProductDetail(String sku, ToolContext context) {
        return TurnData.from(context).query("item", sku, () -> inventory.detail(sku));
    }

    @Tool(description = "按供应商生成补货建议和金额，已扣除在途。不限范围传空 filter 对象。")
    public TurnData.Data getReplenishmentPlan(Criteria filter, ToolContext context) {
        return TurnData.from(context).query("plan", filter, () -> inventory.plan(filter.filter()));
    }

    @Tool(description = "查询本人采购单，未限定的字段均省略。状态 PENDING 待入库、RECEIVED 已入库、CANCELLED 已取消。")
    public TurnData.Data searchPurchaseOrders(@ToolParam(required = false) String orderNo,
            @ToolParam(required = false) String supplier, @ToolParam(required = false) String status,
            @ToolParam(required = false) String sku, @ToolParam(required = false) Integer page, ToolContext context) {
        var turn = TurnData.from(context);
        var filter = new PurchaseQuery.Filter(orderNo, supplier, status, sku);
        return turn.query("orders", filter, () -> purchases.search(turn.actor(), filter, page == null ? 1 : page, 20));
    }

    @Tool(description = "以真实采购单号查询本人订单详情，取消或收货前调用。多单匹配时先展示列表让用户选单。")
    public TurnData.Data getPurchaseOrderDetail(String orderNo, ToolContext context) {
        var turn = TurnData.from(context);
        return turn.query("order", orderNo, () -> purchases.detail(turn.actor(), orderNo));
    }
}
