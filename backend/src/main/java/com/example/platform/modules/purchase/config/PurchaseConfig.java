package com.example.platform.modules.purchase.config;

import com.example.platform.modules.purchase.mapper.PurchaseMapper;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("procurement")
@MapperScan(basePackageClasses = PurchaseMapper.class)
class PurchaseConfig {}
