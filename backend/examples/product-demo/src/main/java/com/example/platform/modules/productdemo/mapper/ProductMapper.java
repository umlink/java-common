package com.example.platform.modules.productdemo.mapper;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.example.platform.modules.productdemo.domain.Product;
import com.example.platform.modules.productdemo.domain.ProductOwner;
import org.apache.ibatis.annotations.Param;

public interface ProductMapper {
    int insert(@Param("owner") ProductOwner owner, @Param("product") Product product);

    Product find(@Param("owner") ProductOwner owner, @Param("sku") String sku);

    Product findCurrent(@Param("owner") ProductOwner owner, @Param("sku") String sku);

    IPage<Product> list(IPage<Product> page, @Param("owner") ProductOwner owner, @Param("sku") String sku);

    int update(@Param("owner") ProductOwner owner, @Param("product") Product product);

    int delete(@Param("owner") ProductOwner owner, @Param("sku") String sku);
}
