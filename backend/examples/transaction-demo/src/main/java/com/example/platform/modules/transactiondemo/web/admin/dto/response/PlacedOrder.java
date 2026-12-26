package com.example.platform.modules.transactiondemo.web.admin.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "DemoPlacedOrder")
public record PlacedOrder(String id) {}
