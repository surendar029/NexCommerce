package dev.project.orderservice.client;

import dev.project.orderservice.dto.InventoryDetails;
import dev.project.orderservice.dto.StockRequest;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

@FeignClient(name = "inventory-service")
public interface InventoryClient {

    @GetMapping("/api/v1/inventory/{productId}")
    InventoryDetails getInventory(@PathVariable("productId") Long productId);

    @PostMapping("/api/v1/inventory/reserve")
    void reserveStock(@RequestBody StockRequest request);

    @PostMapping("/api/v1/inventory/confirm")
    void confirmReservation(@RequestBody StockRequest request);

    @PostMapping("/api/v1/inventory/release")
    void releaseReservation(@RequestBody StockRequest request);
}
