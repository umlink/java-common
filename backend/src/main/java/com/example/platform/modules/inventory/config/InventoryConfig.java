package com.example.platform.modules.inventory.config;

import com.example.platform.modules.inventory.mapper.StockMapper;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("procurement")
@MapperScan(basePackageClasses = StockMapper.class)
class InventoryConfig {}
