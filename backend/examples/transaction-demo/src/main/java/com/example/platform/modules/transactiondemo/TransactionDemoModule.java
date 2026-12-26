package com.example.platform.modules.transactiondemo;

import com.example.platform.modules.transactiondemo.mapper.InventoryMapper;
import com.example.platform.modules.transactiondemo.mapper.OrderMapper;
import com.example.platform.modules.transactiondemo.mapper.OrderStatusTypeHandler;
import com.example.platform.modules.transactiondemo.service.OrderService;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FullyQualifiedAnnotationBeanNameGenerator;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile(TransactionDemoModule.PROFILE)
@MapperScan(basePackageClasses = OrderMapper.class, nameGenerator = FullyQualifiedAnnotationBeanNameGenerator.class)
public class TransactionDemoModule {
    public static final String PROFILE = "transaction-demo";

    @Bean
    OrderStatusTypeHandler transactionDemoOrderStatusTypeHandler() {
        return new OrderStatusTypeHandler();
    }

    @Bean
    OrderService transactionDemoOrderService(OrderMapper orders, InventoryMapper inventory) {
        return new OrderService(orders, inventory);
    }
}
