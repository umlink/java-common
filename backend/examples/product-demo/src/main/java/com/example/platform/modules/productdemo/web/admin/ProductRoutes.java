package com.example.platform.modules.productdemo.web.admin;

import com.example.platform.common.web.ApiPaths;

public final class ProductRoutes {
    public static final String SEGMENT = "${platform.api.modules.product:product}";
    public static final String PRODUCTS = ApiPaths.ROOT + "/" + SEGMENT + "/admin/products";
    public static final String ITEM = "/{sku}";
    public static final String UPDATE = ITEM + "/update";
    public static final String DELETE = ITEM + "/delete";

    private ProductRoutes() {}
}
