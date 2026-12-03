package com.b2b.orders.infrastructure.web;

import com.b2b.orders.application.port.in.GetOrderUseCase;
import com.b2b.orders.application.port.in.OrderQueryOutcome;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** Read-only query of the stored result of an order. No authentication: the service is internal (see the contract). */
@RestController
public class OrderController {

    private final GetOrderUseCase useCase;
    private final ApiExceptionHandler problems;

    public OrderController(GetOrderUseCase useCase, ApiExceptionHandler problems) {
        this.useCase = useCase;
        this.problems = problems;
    }

    @GetMapping("/orders/{orderId}")
    public ResponseEntity<Object> get(@PathVariable String orderId, HttpServletRequest request) {
        return switch (useCase.find(orderId)) {
            case OrderQueryOutcome.Found found -> ResponseEntity.ok(OrderResponseMapper.toResponse(found.result()));
            case OrderQueryOutcome.NotFound notFound ->
                problems.respond(ProblemType.ORDER_NOT_FOUND, HttpStatus.NOT_FOUND, request);
            case OrderQueryOutcome.InvalidId invalid ->
                problems.respond(ProblemType.INVALID_ORDER_ID, HttpStatus.BAD_REQUEST, request);
        };
    }
}
