package dev.project.orderservice.controller;

import dev.project.orderservice.dto.CreateOrderRequest;
import dev.project.orderservice.dto.OrderResponse;
import dev.project.orderservice.exception.OrderProcessingException;
import dev.project.orderservice.service.IdempotencyService;
import dev.project.orderservice.service.OrderService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.util.List;

@RestController
@RequestMapping({"/api/v1/orders", "/api/v1/order"})
public class OrderController {

    private final OrderService orderService;
    private final IdempotencyService idempotencyService;

    public OrderController(OrderService orderService, IdempotencyService idempotencyService) {
        this.orderService = orderService;
        this.idempotencyService = idempotencyService;
    }

    @PostMapping
    public ResponseEntity<OrderResponse> createOrder(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody CreateOrderRequest request
    ) {
        // Prevent concurrent double-submissions using Redis SETNX lock (10-minute hold)
        if (idempotencyKey != null && !idempotencyService.acquireLock(idempotencyKey, Duration.ofMinutes(10))) {
            throw new OrderProcessingException("A request with Idempotency-Key '" + idempotencyKey + "' is currently being processed or was completed.");
        }

        try {
            return ResponseEntity.status(HttpStatus.CREATED).body(orderService.createOrder(request));
        } catch (Exception e) {
            // Release lock on error so customer can retry
            idempotencyService.releaseLock(idempotencyKey);
            throw e;
        }
    }

    @GetMapping("/{id}")
    public ResponseEntity<OrderResponse> getOrderById(@PathVariable Long id) {
        return ResponseEntity.ok(orderService.getOrderById(id));
    }

    @GetMapping("/user/{userId}")
    public ResponseEntity<List<OrderResponse>> getOrdersByUserId(@PathVariable Long userId) {
        return ResponseEntity.ok(orderService.getOrdersByUserId(userId));
    }

    @PutMapping("/{id}/cancel")
    public ResponseEntity<OrderResponse> cancelOrder(@PathVariable Long id) {
        return ResponseEntity.ok(orderService.cancelOrder(id));
    }
}
