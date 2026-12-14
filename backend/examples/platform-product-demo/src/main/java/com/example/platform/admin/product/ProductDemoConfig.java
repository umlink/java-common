package com.example.platform.admin.product;

import com.example.platform.product.ProductModule;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile(ProductModule.PROFILE)
@Import(ProductModule.class)
class ProductDemoConfig {}
