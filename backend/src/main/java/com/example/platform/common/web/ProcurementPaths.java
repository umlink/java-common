package com.example.platform.common.web;

/** Shared by MVC and the bearer filter chain. */
public final class ProcurementPaths {
    public static final String INVENTORY = ApiPaths.ROOT + "/inventory/web";
    public static final String PURCHASE = ApiPaths.ROOT + "/purchase/web/orders";
    public static final String CHAT = ApiPaths.ROOT + "/assistant/web/chat";

    private ProcurementPaths() {}
}
