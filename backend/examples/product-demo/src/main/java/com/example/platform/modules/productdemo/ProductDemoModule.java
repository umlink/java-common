package com.example.platform.modules.productdemo;

import com.example.platform.modules.productdemo.mapper.ProductMapper;
import com.example.platform.modules.productdemo.service.ProductService;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FullyQualifiedAnnotationBeanNameGenerator;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile(ProductDemoModule.PROFILE)
@MapperScan(basePackageClasses = ProductMapper.class, nameGenerator = FullyQualifiedAnnotationBeanNameGenerator.class)
public class ProductDemoModule {
    public static final String PROFILE = "product-demo";

    @Bean
    ProductService productDemoService(ProductMapper products) {
        return new ProductService(products);
    }
}
