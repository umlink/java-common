package com.example.platform.product;

import com.example.platform.product.mapper.ProductMapper;
import com.example.platform.product.service.ProductService;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile(ProductModule.PROFILE)
@MapperScan(basePackageClasses = ProductMapper.class)
public class ProductModule {
    public static final String PROFILE = "product-demo";

    @Bean
    ProductService productService(ProductMapper products) {
        return new ProductService(products);
    }
}
