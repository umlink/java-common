package com.example.platform.modules.productdemo.web.admin.controller;

import com.example.platform.common.web.ApiError;
import com.example.platform.common.web.ApiResponse;
import com.example.platform.framework.security.ApiSecurityConfig;
import com.example.platform.framework.web.HttpReplies;
import com.example.platform.framework.web.JsonResponseNegotiation;
import com.example.platform.framework.web.documentation.ApiErrors;
import com.example.platform.modules.productdemo.ProductDemoModule;
import com.example.platform.modules.productdemo.domain.Product;
import com.example.platform.modules.productdemo.domain.ProductOwner;
import com.example.platform.modules.productdemo.service.ProductService;
import com.example.platform.modules.productdemo.web.admin.ProductRoutes;
import com.example.platform.modules.productdemo.web.admin.dto.request.ProductRequest;
import com.example.platform.modules.productdemo.web.admin.dto.response.ProductList;
import com.example.platform.modules.productdemo.web.admin.dto.response.ProductResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.NativeWebRequest;

@RestController
@Profile(ProductDemoModule.PROFILE)
@RequestMapping(value = ProductRoutes.PRODUCTS, produces = MediaType.APPLICATION_JSON_VALUE)
@SecurityRequirement(name = ApiSecurityConfig.BEARER_AUTH)
@Tag(name = "商品示例", description = "仅操作本人商品。查询需要 product.read，写入需要 product.write。编码格式 " + Product.SKU_PATTERN)
public class ProductController {
    private final ProductService products;

    public ProductController(ProductService products) {
        this.products = products;
    }

    @PostMapping(ProductRoutes.ITEM)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "创建商品", description = "重复编码返回 409，原记录不变")
    @ApiErrors({ApiError.FORBIDDEN, ApiError.ALREADY_EXISTS})
    public ApiResponse<ProductResponse> create(@PathVariable String sku, @RequestBody ProductRequest input,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt actor,
            NativeWebRequest request, HttpServletResponse response) throws HttpMediaTypeNotAcceptableException {
        JsonResponseNegotiation.requireAccepted(request);
        Product product = input.toProduct(sku);
        products.create(owner(actor), product);
        return HttpReplies.success(ProductResponse.from(product), response);
    }

    @GetMapping
    @Operation(summary = "分页查询本人的商品", description = "按商品编码精确过滤，结果按编码升序，页码从 1 开始，每页 1 至 100 条")
    @ApiErrors(ApiError.FORBIDDEN)
    public ApiResponse<ProductList> list(@RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size, @RequestParam(required = false) String sku,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt actor,
            HttpServletResponse response) {
        var result = products.list(owner(actor), sku, page, size);
        var records = result.records().stream().map(ProductResponse::from).toList();
        return HttpReplies.success(new ProductList(page, size, records, result.total()), response);
    }

    @GetMapping(ProductRoutes.ITEM)
    @Operation(summary = "查询商品详情")
    @ApiErrors({ApiError.FORBIDDEN, ApiError.NOT_FOUND})
    public ApiResponse<ProductResponse> get(@PathVariable String sku,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt actor, HttpServletResponse response) {
        return HttpReplies.success(ProductResponse.from(products.get(owner(actor), sku)), response);
    }

    @PostMapping(ProductRoutes.UPDATE)
    @Operation(summary = "更新商品名称和价格")
    @ApiErrors({ApiError.FORBIDDEN, ApiError.NOT_FOUND})
    public ApiResponse<ProductResponse> update(@PathVariable String sku, @RequestBody ProductRequest input,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt actor,
            NativeWebRequest request, HttpServletResponse response) throws HttpMediaTypeNotAcceptableException {
        JsonResponseNegotiation.requireAccepted(request);
        Product product = input.toProduct(sku);
        products.update(owner(actor), product);
        return HttpReplies.success(ProductResponse.from(product), response);
    }

    @PostMapping(ProductRoutes.DELETE)
    @Operation(summary = "删除商品")
    @ApiErrors({ApiError.FORBIDDEN, ApiError.NOT_FOUND})
    public ApiResponse<Void> delete(@PathVariable String sku,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt actor,
            NativeWebRequest request, HttpServletResponse response) throws HttpMediaTypeNotAcceptableException {
        JsonResponseNegotiation.requireAccepted(request);
        products.delete(owner(actor), sku);
        return HttpReplies.success(null, response);
    }

    private static ProductOwner owner(Jwt actor) {
        return new ProductOwner(actor.getClaimAsString("iss"), actor.getSubject());
    }

    @ExceptionHandler(Product.Invalid.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    ApiResponse<Void> invalid(Product.Invalid error, HttpServletResponse response) {
        return HttpReplies.error(ApiError.VALIDATION_FAILED, error.getMessage(), response);
    }

    @ExceptionHandler(ProductService.NotFound.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    ApiResponse<Void> missing(HttpServletResponse response) {
        return HttpReplies.error(ApiError.NOT_FOUND, response);
    }

    @ExceptionHandler(ProductService.AlreadyExists.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    ApiResponse<Void> conflict(HttpServletResponse response) {
        return HttpReplies.error(ApiError.ALREADY_EXISTS, response);
    }
}
