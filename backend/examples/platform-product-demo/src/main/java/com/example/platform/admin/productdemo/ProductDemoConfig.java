package com.example.platform.admin.productdemo;

import com.example.platform.productdemo.ProductDemoModule;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile(ProductDemoModule.PROFILE)
@Import(ProductDemoModule.class)
class ProductDemoConfig {}
