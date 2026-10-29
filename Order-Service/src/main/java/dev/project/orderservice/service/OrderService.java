package dev.project.orderservice.service;

import dev.project.orderservice.client.InventoryClient;
import dev.project.orderservice.client.ProductClient;
import dev.project.orderservice.dto.*;
import dev.project.orderservice.entity.OrderEntity;
import dev.project.orderservice.entity.OrderItemEntity;
import dev.project.orderservice.entity.OrderStatus;
import dev.project.orderservice.event.OrderEvent;
import dev.project.orderservice.exception.OrderNotFoundException;
import dev.project.orderservice.exception.OrderProcessingException;
import dev.project.orderservice.producer.OrderEventProducer;
import dev.project.orderservice.repository.OrderRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Slf4j
@Service
public class OrderService {

    private final OrderRepository orderRepository;
    private final ProductClient productClient;
    private final InventoryClient inventoryClient;
    private final OrderEventProducer orderEventProducer;

    public OrderService(OrderRepository orderRepository,
                        ProductClient productClient,
                        InventoryClient inventoryClient,
                        OrderEventProducer orderEventProducer) {
        this.orderRepository = orderRepository;
        this.productClient = productClient;
        this.inventoryClient = inventoryClient;
        this.orderEventProducer = orderEventProducer;
    }

    @Transactional
    public OrderResponse createOrder(CreateOrderRequest request) {
        List<StockRequest> reservedItems = new ArrayList<>();

        OrderEntity order = OrderEntity.builder()
                .userId(request.userId())
                .orderStatus(OrderStatus.CONFIRMED)
                .shippingAddress(request.shippingAddress())
                .totalAmount(BigDecimal.ZERO)
                .build();

        BigDecimal total = BigDecimal.ZERO;

        try {
            for (OrderItemRequest itemReq : request.items()) {
                // 1. Fetch product snapshot from Product-Service
                ProductDetails product;
                try {
                    product = productClient.getProduct(itemReq.productId());
                } catch (Exception e) {
                    throw new OrderProcessingException("Product not found with ID: " + itemReq.productId());
                }

                if (product == null) {
                    throw new OrderProcessingException("Product not found with ID: " + itemReq.productId());
                }

                // 2. Reserve stock in Inventory-Service
                StockRequest stockReq = new StockRequest(itemReq.productId(), itemReq.quantity());
                try {
                    inventoryClient.reserveStock(stockReq);
                    reservedItems.add(stockReq);
                } catch (Exception e) {
                    throw new OrderProcessingException(
                            "Insufficient stock or error reserving product '" + product.name() + "' (ID: " + itemReq.productId() + ")"
                    );
                }

                // 3. Build line item snapshot
                BigDecimal subtotal = product.price().multiply(BigDecimal.valueOf(itemReq.quantity()));
                total = total.add(subtotal);

                OrderItemEntity itemEntity = OrderItemEntity.builder()
                        .productId(product.id())
                        .productName(product.name())
                        .price(product.price())
                        .quantity(itemReq.quantity())
                        .subtotal(subtotal)
                        .build();

                order.addItem(itemEntity);
            }

            order.setTotalAmount(total);

            // 4. Save order to PostgreSQL
            OrderEntity savedOrder = orderRepository.save(order);

            // 5. Confirm reservations in Inventory-Service
            for (StockRequest stockReq : reservedItems) {
                try {
                    inventoryClient.confirmReservation(stockReq);
                } catch (Exception e) {
                    log.error("Failed to confirm reservation for product: {}", stockReq.productId(), e);
                }
            }

            log.info("Order successfully created with ID: {}", savedOrder.getId());
            OrderResponse response = mapToOrderResponse(savedOrder);

            // 6. Publish Order Event to Kafka
            orderEventProducer.publishEvent(buildOrderEvent(response, OrderEvent.EventType.ORDER_CONFIRMED));

            return response;

        } catch (Exception e) {
            // Compensating transaction (Saga rollback): release any reserved stock
            log.error("Order creation failed. Rolling back reserved stock: {}", reservedItems, e);
            for (StockRequest stockReq : reservedItems) {
                try {
                    inventoryClient.releaseReservation(stockReq);
                } catch (Exception releaseEx) {
                    log.error("Failed to release stock for product: {} during rollback", stockReq.productId(), releaseEx);
                }
            }

            if (e instanceof OrderProcessingException) {
                throw (OrderProcessingException) e;
            }
            throw new OrderProcessingException("Failed to process order: " + e.getMessage(), e);
        }
    }

    @Transactional(readOnly = true)
    public OrderResponse getOrderById(Long id) {
        OrderEntity order = orderRepository.findById(id)
                .orElseThrow(() -> new OrderNotFoundException("Order not found with ID: " + id));
        return mapToOrderResponse(order);
    }

    @Transactional(readOnly = true)
    public List<OrderResponse> getOrdersByUserId(Long userId) {
        return orderRepository.findByUserIdOrderByCreatedAtDesc(userId).stream()
                .map(this::mapToOrderResponse)
                .toList();
    }

    @Transactional
    public OrderResponse cancelOrder(Long id) {
        OrderEntity order = orderRepository.findById(id)
                .orElseThrow(() -> new OrderNotFoundException("Order not found with ID: " + id));

        if (order.getOrderStatus() == OrderStatus.CANCELLED) {
            throw new OrderProcessingException("Order is already cancelled");
        }

        order.setOrderStatus(OrderStatus.CANCELLED);
        OrderEntity savedOrder = orderRepository.save(order);
        log.info("Order ID {} was cancelled", id);

        OrderResponse response = mapToOrderResponse(savedOrder);

        // Publish Cancel Event to Kafka
        orderEventProducer.publishEvent(buildOrderEvent(response, OrderEvent.EventType.ORDER_CANCELLED));

        return response;
    }

    private OrderResponse mapToOrderResponse(OrderEntity order) {
        List<OrderItemResponse> itemResponses = order.getItems() != null
                ? order.getItems().stream()
                .map(item -> OrderItemResponse.builder()
                        .id(item.getId())
                        .productId(item.getProductId())
                        .productName(item.getProductName())
                        .price(item.getPrice())
                        .quantity(item.getQuantity())
                        .subtotal(item.getSubtotal())
                        .build())
                .toList()
                : List.of();

        return OrderResponse.builder()
                .orderId(order.getId())
                .userId(order.getUserId())
                .status(order.getOrderStatus())
                .totalAmount(order.getTotalAmount())
                .shippingAddress(order.getShippingAddress())
                .items(itemResponses)
                .createdAt(order.getCreatedAt())
                .build();
    }

    private OrderEvent buildOrderEvent(OrderResponse response, OrderEvent.EventType eventType) {
        return OrderEvent.builder()
                .orderId(response.orderId())
                .userId(response.userId())
                .totalAmount(response.totalAmount())
                .shippingAddress(response.shippingAddress())
                .items(response.items())
                .timestamp(LocalDateTime.now())
                .eventType(eventType)
                .build();
    }
}
