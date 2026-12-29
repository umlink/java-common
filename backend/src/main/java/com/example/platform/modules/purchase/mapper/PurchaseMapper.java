package com.example.platform.modules.purchase.mapper;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.example.platform.common.Actor;
import com.example.platform.modules.purchase.api.PurchaseQuery.Filter;
import com.example.platform.modules.purchase.domain.PurchaseLine;
import com.example.platform.modules.purchase.domain.PurchaseOrder;
import com.example.platform.modules.purchase.domain.PurchaseOrder.Status;
import java.util.List;
import org.apache.ibatis.annotations.Param;

public interface PurchaseMapper {
    List<PurchaseOrder> search(IPage<PurchaseOrder> page, Actor actor, Filter filter);
    List<PurchaseLine> items(@Param("orders") List<String> orders);
    PurchaseOrder find(Actor actor, String orderNo, boolean lock);
    void claim(Actor actor, String orderNo, String key, String supplier, String remark);
    PurchaseOrder lockedCreation(Actor actor, String key);
    void insertItems(@Param("lines") List<PurchaseLine> lines);
    int finish(String orderNo, Status status);
}
