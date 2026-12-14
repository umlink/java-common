package com.example.platform.modules.transactiondemo.web.admin;

import com.example.platform.common.web.ApiPaths;

public final class OrderRoutes {
    public static final String SEGMENT = "${platform.api.modules.transaction:transaction}";
    public static final String ORDERS = ApiPaths.ROOT + "/" + SEGMENT + "/admin/orders";
    public static final String CANCEL = "/{id}/cancel";
    public static final String COMPLETE = "/{id}/complete";

    private OrderRoutes() {}
}
