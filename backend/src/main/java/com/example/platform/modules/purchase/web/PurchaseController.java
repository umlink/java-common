package com.example.platform.modules.purchase.web;

import com.example.platform.common.Actor;
import com.example.platform.common.PageResult;
import com.example.platform.common.UseCaseException;
import com.example.platform.common.web.ApiResponse;
import com.example.platform.common.web.ProcurementPaths;
import com.example.platform.framework.security.ApiSecurityConfig;
import com.example.platform.framework.web.HttpReplies;
import com.example.platform.framework.web.JsonResponseNegotiation;
import com.example.platform.framework.web.documentation.ApiErrors;
import com.example.platform.modules.inventory.api.InventoryChange.Selection;
import com.example.platform.modules.purchase.api.PurchaseQuery;
import com.example.platform.modules.purchase.api.PurchaseQuery.Detail;
import com.example.platform.modules.purchase.api.PurchaseQuery.Filter;
import com.example.platform.modules.purchase.api.PurchaseQuery.Summary;
import com.example.platform.modules.purchase.service.PurchaseService;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletResponse;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.NativeWebRequest;

import static com.example.platform.common.web.ApiError.FORBIDDEN;
import static com.example.platform.common.web.ApiError.IDEMPOTENCY_KEY_REUSED;
import static com.example.platform.common.web.ApiError.NOT_FOUND;
import static com.example.platform.common.web.ApiError.STATE_CONFLICT;

@RestController
@Profile("procurement")
@RequestMapping(value = ProcurementPaths.PURCHASE, produces = MediaType.APPLICATION_JSON_VALUE)
@SecurityRequirement(name = ApiSecurityConfig.BEARER_AUTH)
public class PurchaseController {
    private final PurchaseQuery query;
    private final PurchaseService service;

    public PurchaseController(PurchaseQuery query, PurchaseService service) {
        this.query = query;
        this.service = service;
    }

    public record Draft(String supplier, String remark, List<DraftLine> items) {}
    public record DraftLine(String sku, BigDecimal quantity, BigDecimal version) {}
    public record Created(String orderNo) {}
    public record Finished(String orderNo, String status) {}

    @GetMapping
    @ApiErrors(FORBIDDEN)
    public ApiResponse<PageResult<Summary>> list(@Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @ParameterObject Filter filter, @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "20") int size, HttpServletResponse response) {
        return HttpReplies.success(query.search(actor(jwt), filter, page, size), response);
    }

    @GetMapping("/{orderNo}")
    @ApiErrors({FORBIDDEN, NOT_FOUND})
    public ApiResponse<Detail> detail(@Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @PathVariable String orderNo, HttpServletResponse response) {
        return HttpReplies.success(query.detail(actor(jwt), orderNo), response);
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @ApiErrors({FORBIDDEN, STATE_CONFLICT, IDEMPOTENCY_KEY_REUSED})
    public ApiResponse<Created> create(@Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @RequestHeader("Idempotency-Key") UUID key, @RequestBody Draft body,
            NativeWebRequest request, HttpServletResponse response) throws HttpMediaTypeNotAcceptableException {
        JsonResponseNegotiation.requireAccepted(request);
        if (body.items() == null) {
            throw new UseCaseException(UseCaseException.Reason.INVALID, "请选择采购商品");
        }
        var intent = new PurchaseService.Intent(body.supplier(), body.remark(),
                body.items().stream().map(PurchaseController::selection).toList());
        return HttpReplies.success(new Created(service.create(actor(jwt), key, intent)), response);
    }

    @PostMapping("/{orderNo}/receive")
    @ApiErrors({FORBIDDEN, NOT_FOUND, STATE_CONFLICT})
    public ApiResponse<Finished> receive(@Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @PathVariable String orderNo, NativeWebRequest request, HttpServletResponse response)
            throws HttpMediaTypeNotAcceptableException {
        JsonResponseNegotiation.requireAccepted(request);
        return HttpReplies.success(new Finished(orderNo, service.receive(actor(jwt), orderNo).name()), response);
    }

    @PostMapping("/{orderNo}/cancel")
    @ApiErrors({FORBIDDEN, NOT_FOUND, STATE_CONFLICT})
    public ApiResponse<Finished> cancel(@Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @PathVariable String orderNo, NativeWebRequest request, HttpServletResponse response)
            throws HttpMediaTypeNotAcceptableException {
        JsonResponseNegotiation.requireAccepted(request);
        return HttpReplies.success(new Finished(orderNo, service.cancel(actor(jwt), orderNo).name()), response);
    }

    private static Selection selection(DraftLine line) {
        if (line == null || line.sku() == null || !line.sku().matches("[a-zA-Z0-9_-]{1,32}")
                || line.quantity() == null || line.quantity().signum() < 1
                || line.version() == null || line.version().signum() < 1) {
            throw new UseCaseException(UseCaseException.Reason.INVALID, "请核对商品、数量和库存版本");
        }
        try {
            return new Selection(line.sku(), line.quantity().intValueExact(), line.version().longValueExact());
        } catch (ArithmeticException ex) {
            throw new UseCaseException(UseCaseException.Reason.INVALID, "数量和版本必须是有效正整数");
        }
    }

    private static Actor actor(Jwt jwt) {
        return new Actor(jwt.getClaimAsString("iss"), jwt.getSubject());
    }
}
