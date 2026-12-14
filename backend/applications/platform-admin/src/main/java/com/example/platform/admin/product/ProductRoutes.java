package com.example.platform.admin.product;

import com.example.platform.common.web.ApiPaths;

public final class ProductRoutes {
    public static final String SEGMENT = "${platform.api.modules.product:product}";
    public static final String PRODUCTS = ApiPaths.ROOT + "/" + SEGMENT + "/admin/products";

    private ProductRoutes() {}
}
