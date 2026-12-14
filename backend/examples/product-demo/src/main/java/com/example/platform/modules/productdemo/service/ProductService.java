package com.example.platform.modules.productdemo.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.example.platform.modules.productdemo.domain.Product;
import com.example.platform.modules.productdemo.domain.ProductOwner;
import com.example.platform.modules.productdemo.mapper.ProductMapper;
import java.util.List;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;

public class ProductService {
    private final ProductMapper products;

    public ProductService(ProductMapper products) {
        this.products = products;
    }

    public void create(ProductOwner owner, Product product) {
        try {
            if (products.insert(owner, product) != 1) {
                throw new IllegalStateException("Expected one new product");
            }
        } catch (DuplicateKeyException ex) {
            throw new AlreadyExists(ex);
        }
    }

    public Product get(ProductOwner owner, String sku) {
        Product.requireSku(sku);
        Product product = products.find(owner, sku);
        if (product == null) {
            throw new NotFound();
        }
        return product;
    }

    public ProductPage list(ProductOwner owner, String sku, int page, int size) {
        if (page < 1 || size < 1 || size > 100) {
            throw new Product.Invalid("页码从 1 开始，每页 1 至 100 条");
        }
        if (sku != null) {
            Product.requireSku(sku);
        }
        var result = products.list(new Page<>(page, size), owner, sku);
        return new ProductPage(result.getRecords(), result.getTotal());
    }

    @Transactional
    public void update(ProductOwner owner, Product product) {
        int changed = products.update(owner, product);
        // Zero can mean unchanged (useAffectedRows) or missing. A concurrent insert alone is not success.
        if (changed == 0 && !product.equals(products.findCurrent(owner, product.sku()))) {
            throw new NotFound();
        }
    }

    public void delete(ProductOwner owner, String sku) {
        Product.requireSku(sku);
        if (products.delete(owner, sku) == 0) {
            throw new NotFound();
        }
    }

    public record ProductPage(List<Product> records, long total) {
        public ProductPage {
            records = List.copyOf(records);
        }
    }

    public static final class NotFound extends RuntimeException {}

    public static final class AlreadyExists extends RuntimeException {
        AlreadyExists(DuplicateKeyException cause) {
            super(cause);
        }
    }
}
