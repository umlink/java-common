package com.example.platform.transactiondemo;

import com.example.platform.transactiondemo.mapper.InventoryMapper;
import com.example.platform.transactiondemo.mapper.OrderMapper;
import com.example.platform.transactiondemo.mapper.OrderStatusTypeHandler;
import com.example.platform.transactiondemo.service.OrderService;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile(TransactionDemoModule.PROFILE)
@MapperScan(basePackageClasses = OrderMapper.class)
public class TransactionDemoModule {
    public static final String PROFILE = "transaction-demo";

    @Bean
    OrderStatusTypeHandler orderStatusTypeHandler() {
        return new OrderStatusTypeHandler();
    }

    @Bean
    OrderService orderService(OrderMapper orders, InventoryMapper inventory) {
        return new OrderService(orders, inventory);
    }
}
