package com.example.platform.modules.inventory.web;

import com.example.platform.common.PageResult;
import com.example.platform.common.UseCaseException;
import com.example.platform.common.web.ApiResponse;
import com.example.platform.common.web.ProcurementPaths;
import com.example.platform.framework.security.ApiSecurityConfig;
import com.example.platform.framework.web.HttpReplies;
import com.example.platform.framework.web.documentation.ApiErrors;
import com.example.platform.modules.inventory.api.InventoryQuery;
import com.example.platform.modules.inventory.api.InventoryQuery.Filter;
import com.example.platform.modules.inventory.api.InventoryQuery.Item;
import com.example.platform.modules.inventory.api.InventoryQuery.Overview;
import com.example.platform.modules.inventory.api.InventoryQuery.Plan;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletResponse;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import static com.example.platform.common.web.ApiError.FORBIDDEN;
import static com.example.platform.common.web.ApiError.NOT_FOUND;

@RestController
@Profile("procurement")
@RequestMapping(value = ProcurementPaths.INVENTORY, produces = MediaType.APPLICATION_JSON_VALUE)
@SecurityRequirement(name = ApiSecurityConfig.BEARER_AUTH)
public class InventoryController {
    private final InventoryQuery inventory;

    public InventoryController(InventoryQuery inventory) {
        this.inventory = inventory;
    }

    @GetMapping("/overview")
    @ApiErrors(FORBIDDEN)
    public ApiResponse<Overview> overview(@ParameterObject Filter filter, HttpServletResponse response) {
        return HttpReplies.success(inventory.overview(checked(filter)), response);
    }

    @GetMapping("/products")
    @ApiErrors(FORBIDDEN)
    public ApiResponse<PageResult<Item>> products(@ParameterObject Filter filter,
            @RequestParam(defaultValue = "1") long page, @RequestParam(defaultValue = "20") int size,
            HttpServletResponse response) {
        return HttpReplies.success(inventory.search(checked(filter), page, size), response);
    }

    @GetMapping("/products/{sku}")
    @ApiErrors({FORBIDDEN, NOT_FOUND})
    public ApiResponse<Item> product(@PathVariable String sku, HttpServletResponse response) {
        return HttpReplies.success(inventory.detail(sku), response);
    }

    @GetMapping("/replenishment")
    @ApiErrors(FORBIDDEN)
    public ApiResponse<Plan> plan(@ParameterObject Filter filter, HttpServletResponse response) {
        return HttpReplies.success(inventory.plan(checked(filter)), response);
    }

    private static Filter checked(Filter filter) {
        if (filter.skus() != null && filter.skus().size() > 100) {
            throw new UseCaseException(UseCaseException.Reason.INVALID, "一次最多核对 100 种商品");
        }
        return filter;
    }
}
