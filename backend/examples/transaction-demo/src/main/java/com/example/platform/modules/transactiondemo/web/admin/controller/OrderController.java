package com.example.platform.modules.transactiondemo.web.admin.controller;

import com.example.platform.common.web.ApiError;
import com.example.platform.common.web.ApiResponse;
import com.example.platform.framework.security.ApiSecurityConfig;
import com.example.platform.framework.web.HttpReplies;
import com.example.platform.framework.web.JsonResponseNegotiation;
import com.example.platform.framework.web.documentation.ApiErrors;
import com.example.platform.modules.transactiondemo.TransactionDemoModule;
import com.example.platform.modules.transactiondemo.domain.Buyer;
import com.example.platform.modules.transactiondemo.domain.Order;
import com.example.platform.modules.transactiondemo.domain.OrderIntent;
import com.example.platform.modules.transactiondemo.service.OrderService;
import com.example.platform.modules.transactiondemo.web.admin.OrderRoutes;
import com.example.platform.modules.transactiondemo.web.admin.dto.request.PlaceOrderRequest;
import com.example.platform.modules.transactiondemo.web.admin.dto.response.PlacedOrder;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletResponse;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.NativeWebRequest;

@RestController
@Profile(TransactionDemoModule.PROFILE)
@RequestMapping(value = OrderRoutes.ORDERS, produces = MediaType.APPLICATION_JSON_VALUE)
@SecurityRequirement(name = ApiSecurityConfig.BEARER_AUTH)
public class OrderController {
    private final OrderService orders;

    public OrderController(OrderService orders) {
        this.orders = orders;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "下单并预留库存", description = "需 order.write。同键同参返回原订单 ID，库存不足返回 STATE_CONFLICT。")
    @ApiErrors({ApiError.FORBIDDEN, ApiError.IDEMPOTENCY_KEY_REUSED, ApiError.STATE_CONFLICT})
    public ApiResponse<PlacedOrder> place(
            @Parameter(schema = @Schema(pattern = OrderIntent.KEY_PATTERN)) @RequestHeader("Idempotency-Key") String key,
            @RequestBody PlaceOrderRequest input, @Parameter(hidden = true) @AuthenticationPrincipal Jwt actor,
            NativeWebRequest request, HttpServletResponse response) throws HttpMediaTypeNotAcceptableException {
        JsonResponseNegotiation.requireAccepted(request);
        String id = orders.place(buyer(actor), input.toIntent(key));
        return HttpReplies.success(new PlacedOrder(id), response);
    }

    @PostMapping(OrderRoutes.CANCEL)
    @Operation(summary = "取消本人订单并归还库存", description = "需 order.write。可重复取消，已完成的订单不可取消。")
    @ApiErrors({ApiError.FORBIDDEN, ApiError.NOT_FOUND, ApiError.STATE_CONFLICT})
    public ApiResponse<Void> cancel(@PathVariable UUID id, @Parameter(hidden = true) @AuthenticationPrincipal Jwt actor,
            NativeWebRequest request, HttpServletResponse response) throws HttpMediaTypeNotAcceptableException {
        JsonResponseNegotiation.requireAccepted(request);
        orders.cancel(buyer(actor), id.toString());
        return HttpReplies.success(null, response);
    }

    @PostMapping(OrderRoutes.COMPLETE)
    @Operation(summary = "完成本人订单", description = "需 order.write。可重复完成，已取消的订单不可完成。")
    @ApiErrors({ApiError.FORBIDDEN, ApiError.NOT_FOUND, ApiError.STATE_CONFLICT})
    public ApiResponse<Void> complete(@PathVariable UUID id, @Parameter(hidden = true) @AuthenticationPrincipal Jwt actor,
            NativeWebRequest request, HttpServletResponse response) throws HttpMediaTypeNotAcceptableException {
        JsonResponseNegotiation.requireAccepted(request);
        orders.complete(buyer(actor), id.toString());
        return HttpReplies.success(null, response);
    }

    private static Buyer buyer(Jwt actor) {
        return new Buyer(actor.getClaimAsString("iss"), actor.getSubject());
    }

    @ExceptionHandler(OrderIntent.Invalid.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    ApiResponse<Void> invalid(OrderIntent.Invalid error, HttpServletResponse response) {
        return HttpReplies.error(ApiError.VALIDATION_FAILED, error.getMessage(), response);
    }

    @ExceptionHandler(OrderService.NotFound.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    ApiResponse<Void> missing(HttpServletResponse response) {
        return HttpReplies.error(ApiError.NOT_FOUND, response);
    }

    @ExceptionHandler(OrderService.KeyReused.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    ApiResponse<Void> reused(HttpServletResponse response) {
        return HttpReplies.error(ApiError.IDEMPOTENCY_KEY_REUSED, response);
    }

    @ExceptionHandler(OrderService.InsufficientStock.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    ApiResponse<Void> insufficientStock(HttpServletResponse response) {
        return HttpReplies.error(ApiError.STATE_CONFLICT, "库存不足", response);
    }

    @ExceptionHandler(Order.InvalidTransition.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    ApiResponse<Void> invalidTransition(HttpServletResponse response) {
        return HttpReplies.error(ApiError.STATE_CONFLICT, response);
    }
}
