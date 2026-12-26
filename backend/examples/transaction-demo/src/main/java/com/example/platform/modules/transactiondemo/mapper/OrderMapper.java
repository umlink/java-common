package com.example.platform.modules.transactiondemo.mapper;

import com.example.platform.modules.transactiondemo.domain.Buyer;
import com.example.platform.modules.transactiondemo.domain.Order;
import com.example.platform.modules.transactiondemo.domain.OrderIntent;
import org.apache.ibatis.annotations.Param;

public interface OrderMapper {
    void insertOrKeep(@Param("id") String id, @Param("buyer") Buyer buyer, @Param("intent") OrderIntent intent,
                      @Param("initial") Order.Status initial);

    Order findCreation(@Param("buyer") Buyer buyer, @Param("key") String key);

    Order lockOwned(@Param("buyer") Buyer buyer, @Param("id") String id);

    int finish(@Param("id") String id, @Param("expected") Order.Status expected, @Param("target") Order.Status target);
}
