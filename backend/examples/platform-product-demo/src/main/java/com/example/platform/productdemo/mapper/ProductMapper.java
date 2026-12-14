package com.example.platform.productdemo.mapper;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.example.platform.productdemo.domain.Product;
import com.example.platform.productdemo.domain.ProductOwner;
import org.apache.ibatis.annotations.Param;

public interface ProductMapper {
    int insert(@Param("owner") ProductOwner owner, @Param("product") Product product);

    Product find(@Param("owner") ProductOwner owner, @Param("sku") String sku);

    Product findCurrent(@Param("owner") ProductOwner owner, @Param("sku") String sku);

    IPage<Product> list(IPage<Product> page, @Param("owner") ProductOwner owner);

    int update(@Param("owner") ProductOwner owner, @Param("product") Product product);

    int delete(@Param("owner") ProductOwner owner, @Param("sku") String sku);
}
