package dev.project.orderservice.event;

import dev.project.orderservice.dto.OrderItemResponse;
import lombok.Builder;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

@Builder
public record OrderEvent(
        Long orderId,
        Long userId,
        BigDecimal totalAmount,
        String shippingAddress,
        List<OrderItemResponse> items,
        LocalDateTime timestamp,
        EventType eventType
) {
    public enum EventType {
        ORDER_CREATED,
        ORDER_CONFIRMED,
        ORDER_CANCELLED
    }
}

