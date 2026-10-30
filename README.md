# Distributed E-Commerce Microservices Platform

[![Java 21](https://img.shields.io/badge/Java-21-orange.svg)](https://www.oracle.com/java/)
[![Spring Boot 3](https://img.shields.io/badge/Spring%20Boot-3.x-brightgreen.svg)](https://spring.io/projects/spring-boot)
[![Spring Cloud](https://img.shields.io/badge/Spring%20Cloud-2025.x-blue.svg)](https://spring.io/projects/spring-cloud)
[![Apache Kafka](https://img.shields.io/badge/Apache%20Kafka-3.7-black.svg)](https://kafka.apache.org/)
[![PostgreSQL](https://img.shields.io/badge/PostgreSQL-16-blue.svg)](https://www.postgresql.org/)
[![Elasticsearch](https://img.shields.io/badge/Elasticsearch-9.x-yellowgreen.svg)](https://www.elastic.co/)
[![Docker](https://img.shields.io/badge/Docker-Compose-2496ED.svg)](https://www.docker.com/)

A **production-grade, event-driven E-Commerce backend** architected with **Java 21, Spring Boot 3, and Spring Cloud**. 

Designed using modern distributed-system patterns including **Database-per-Service, Saga-based distributed transaction orchestration, Event-Driven Architecture with Apache Kafka, Edge Security with Spring Cloud Gateway WebFlux, and full-text search indexing via Elasticsearch**.

---

## 🏛️ System Architecture

```mermaid
flowchart TD
    Client([Client / Web / Mobile]) -->|HTTP Port 9090| Gateway["Api-Gateway (:9090)<br/>Spring Cloud WebFlux + JWT"]
    Gateway -.-> Eureka[("Discovery-Service (:8761)<br/>Netflix Eureka")]

    subgraph CoreServices ["Core Microservices"]
        Gateway -->|/api/v1/auth/**| UserService["User-Service (:8081)<br/>Spring Security + JJWT"]
        Gateway -->|/api/v1/products/**| ProductService["Product-Service (:8082)<br/>Catalog & Categories"]
        Gateway -->|/api/v1/inventory/**| InventoryService["Inventory-Service (:8083)<br/>2-Phase Stock Reservation"]
        Gateway -->|/api/v1/search/**| SearchService["Search-Service (:8084)<br/>Fuzzy Product Search"]
        Gateway -->|/api/v1/orders/**| OrderService["Order-Service (:8086)<br/>Saga Orchestrator"]
    end

    subgraph Databases ["Database-per-Service (PostgreSQL 16)"]
        UserService --> DB1[(user_db)]
        ProductService --> DB2[(product_db)]
        InventoryService --> DB3[(inventory_db)]
        OrderService --> DB4[(order_db)]
    end

    subgraph EventBroker ["Event Broker (Apache Kafka 3.7)"]
        ProductService -.->|Topic: product-events| KafkaBroker["Kafka Broker (:9092)"]
        KafkaBroker -->|Auto-Init Stock| InventoryService
        KafkaBroker -->|Sync Index| SearchService
        OrderService -.->|Topic: order-events| KafkaBroker
    end

    subgraph Observability ["Storage & Observability"]
        SearchService --> ES[("Elasticsearch 9.x (:9200)")]
        AllServices["Microservices"] -.-> Zipkin["Zipkin Tracing (:9411)"]
    end

    OrderService -->|OpenFeign: Price Snapshot| ProductService
    OrderService -->|OpenFeign: Reserve / Confirm / Release| InventoryService
```

---

## 📦 Microservices Ecosystem

| Service | Port | Database / Storage | Key Tech Stack | Responsibilities |
| :--- | :---: | :--- | :--- | :--- |
| **Discovery-Service** | `8761` | In-Memory | Netflix Eureka Server | Service registry and dynamic instance discovery. |
| **Api-Gateway** | `9090` | None | Spring Cloud Gateway (WebFlux), JJWT | Single entry point, reactive routing, edge JWT validation, identity header propagation (`X-User-Name`, `X-User-Roles`). |
| **User-Service** | `8081` | PostgreSQL (`user_db`) | Spring Security, JJWT (0.12.5), BCrypt | User registration, authentication, RBAC, stateless JWT issuing. |
| **Product-Service** | `8082` | PostgreSQL (`product_db`) | Spring Data JPA, Kafka Producer, Redis | Product & Category catalog management; publishes `product-events` (`CREATED`, `UPDATED`, `DELETED`); Redis Cache-Aside pattern. |
| **Inventory-Service** | `8083` | PostgreSQL (`inventory_db`) | Spring Data JPA, Kafka Consumer | Listens to `product-events` to auto-initialize inventory; provides 2-phase `/reserve`, `/confirm`, and `/release` stock operations. |
| **Search-Service** | `8084` | Elasticsearch (`:9200`) | Spring Data Elasticsearch, Kafka Consumer | Listens to `product-events` for real-time search indexing; provides fuzzy matching and faceted filtering. |
| **Order-Service** | `8086` | PostgreSQL (`order_db`) | Spring Data JPA, OpenFeign, Kafka Producer, Redis | Orchestrates distributed checkout Saga; validates product prices, reserves inventory, confirms orders, enforces Redis idempotency, and emits `order-events`. |

---

## ⚡ Key Distributed Patterns Implemented

### 1. Saga Orchestration with Compensating Transactions (Order Checkout)
When an order is placed, `Order-Service` coordinates distributed operations without two-phase locks:
1. **Product Validation**: Fetches real-time price and detail snapshots from `Product-Service`.
2. **Stock Reservation**: Holds inventory via `POST /api/v1/inventory/reserve`.
3. **Compensating Rollback**: If stock is insufficient or order persistence fails, `Order-Service` calls `POST /api/v1/inventory/release` to revert reserved stock back to available quantity.
4. **Stock Confirmation**: Once the order is persisted as `CONFIRMED`, calls `POST /api/v1/inventory/confirm` to finalize stock deduction.
5. **Domain Event**: Publishes `ORDER_CONFIRMED` to the `order-events` Kafka topic.

```mermaid
sequenceDiagram
    autonumber
    actor Client
    participant OS as Order-Service
    participant PS as Product-Service
    participant IS as Inventory-Service
    participant K as Kafka Broker

    Client->>OS: POST /api/v1/orders
    OS->>PS: GET /api/v1/products/{id} (Snapshot Price)
    OS->>IS: POST /api/v1/inventory/reserve
    alt Stock Insufficient / Error
        IS-->>OS: 400 Insufficient Stock
        OS->>IS: Compensating Action: /release
        OS-->>Client: 400 Bad Request ("Stock reservation failed")
    else Reservation Succeeded
        OS->>OS: Save OrderEntity (Status: CONFIRMED)
        OS->>IS: POST /api/v1/inventory/confirm
        OS->>K: Publish ORDER_CONFIRMED to order-events
        OS-->>Client: 201 Created (Order Summary)
    end
```

### 2. Event-Driven Architecture (Dual Kafka Streams)
- **`product-events` Topic**: Decouples `Product-Service`. When a product is created or updated, both `Inventory-Service` (to provision stock) and `Search-Service` (to update Elasticsearch) consume the event independently.
- **`order-events` Topic**: Publishes `ORDER_CREATED`, `ORDER_CONFIRMED`, and `ORDER_CANCELLED` for downstream notification and analytics services.

### 3. Distributed Caching & Idempotency (Redis)
- **Cache-Aside Pattern in Product-Service**: Hot product lookups (`/api/v1/products/{id}`) and catalog lists are cached in Redis with a 10-minute TTL. Automatic cache eviction occurs on product updates or deletions.
- **Distributed Concurrency Lock in Order-Service**: Uses Redis `SETNX` on `Idempotency-Key` headers to reject duplicate order submissions and prevent double billing.

### 4. Edge Authentication & Identity Propagation
- `Api-Gateway` runs a custom reactive `GlobalFilter` (`AuthenticationFilter`).
- Public endpoints (`/api/v1/auth/**`, public `GET` catalog queries) bypass validation.
- Secured endpoints (Order checkout, admin updates) validate JWT signatures and expirations.
- Claims are extracted and injected into downstream request headers (`X-User-Name`, `X-User-Roles`), ensuring backend services remain stateless and unaware of raw auth logic.

---

## 🚀 Getting Started

### Prerequisites
- **Java 21 (JDK)**
- **Maven 3.9+**
- **Docker & Docker Compose**

### 1. Start Infrastructure via Docker Compose
Run the pre-configured multi-database PostgreSQL, Kafka, Elasticsearch, Redis, and Zipkin cluster:

```bash
# Recreate volumes to auto-run init-dbs.sql (creates user_db, product_db, inventory_db, order_db)
docker compose down -v
docker compose up -d
```

#### Infrastructure Dashboards:
- **Kafka UI**: [http://localhost:8085](http://localhost:8085)
- **Zipkin Distributed Tracing**: [http://localhost:9411](http://localhost:9411)
- **Elasticsearch API**: [http://localhost:9200](http://localhost:9200)
- **Kibana**: [http://localhost:5601](http://localhost:5601)

### 2. Start Microservices (Startup Order)
Start each service using its Maven wrapper:

```bash
# 1. Service Discovery (Eureka Server)
cd Discovery-Service && ./mvnw spring-boot:run

# 2. API Gateway
cd Api-Gateway && ./mvnw spring-boot:run

# 3. Domain Services (can be started in any order)
cd User-Service && ./mvnw spring-boot:run
cd Product-Service && ./mvnw spring-boot:run
cd Inventory-Service && ./mvnw spring-boot:run
cd Search-Service && ./mvnw spring-boot:run
cd Order-Service && ./mvnw spring-boot:run
```

Eureka Dashboard will be available at [http://localhost:8761](http://localhost:8761) showing all instances registered.

---

## 📬 End-to-End API Walkthrough

All requests should be routed through the **API Gateway** on port `9090`.

### 1. Register a User
```bash
curl -X POST http://localhost:9090/api/v1/auth/register \
  -H "Content-Type: application/json" \
  -d '{
    "username": "john_doe",
    "email": "john@example.com",
    "password": "SecurePassword123!"
  }'
```

### 2. Login & Obtain JWT Token
```bash
curl -X POST http://localhost:9090/api/v1/auth/authenticate \
  -H "Content-Type: application/json" \
  -d '{
    "username": "john_doe",
    "password": "SecurePassword123!"
  }'
```
*Save the returned `token` for subsequent protected requests.*

### 3. Create a Category & Product
```bash
# Create Category
curl -X POST http://localhost:9090/api/v1/categories \
  -H "Content-Type: application/json" \
  -d '{"name": "Electronics"}'

# Create Product (Kafka auto-initializes stock in Inventory & indexes in Elasticsearch)
curl -X POST http://localhost:9090/api/v1/products \
  -H "Content-Type: application/json" \
  -d '{
    "name": "Sony WH-1000XM5 Headphones",
    "description": "Industry-leading wireless noise cancellation headphones",
    "price": 399.99,
    "stockQuantity": 50,
    "categoryId": 1
  }'
```

### 4. Search Products (Fuzzy Matching via Elasticsearch)
```bash
curl "http://localhost:9090/api/v1/search?name=sony&minPrice=100&maxPrice=500"
```

### 5. Place an Order (Saga Checkout with Redis Idempotency)
```bash
curl -X POST http://localhost:9090/api/v1/orders \
  -H "Content-Type: application/json" \
  -H "Authorization: Bearer <YOUR_JWT_TOKEN>" \
  -H "Idempotency-Key: checkout-req-001" \
  -d '{
    "userId": 1,
    "shippingAddress": "742 Evergreen Terrace, Springfield",
    "items": [
      {
        "productId": 1,
        "quantity": 2
      }
    ]
  }'
```

**Response (`201 Created`):**
```json
{
  "orderId": 1,
  "userId": 1,
  "status": "CONFIRMED",
  "totalAmount": 799.98,
  "shippingAddress": "742 Evergreen Terrace, Springfield",
  "items": [
    {
      "id": 1,
      "productId": 1,
      "productName": "Sony WH-1000XM5 Headphones",
      "price": 399.99,
      "quantity": 2,
      "subtotal": 799.98
    }
  ],
  "createdAt": "2026-10-29T23:00:00"
}
```

### 6. Verify Stock Deduction in Inventory
```bash
curl http://localhost:9090/api/v1/inventory/1
# availableQuantity will now show 48 (50 - 2)
```

### 7. Cancel Order (Triggers Event & Rollback)
```bash
curl -X PUT http://localhost:9090/api/v1/orders/1/cancel \
  -H "Authorization: Bearer <YOUR_JWT_TOKEN>"
```

---

## 🛡️ Database-per-Service Isolation

PostgreSQL is partitioned into four distinct databases initialized automatically via [init-dbs.sql](init-dbs.sql):
- `user_db`: Users, roles, permissions.
- `product_db`: Products, categories.
- `inventory_db`: Product stock quantities, reserved allocations.
- `order_db`: Master orders, snapshot line items, order audit statuses.

---

## 📈 Observability & Tracing

- **Micrometer Tracing + Zipkin**: Tracks cross-service HTTP requests (Gateway $\rightarrow$ Order-Service $\rightarrow$ Inventory-Service) with distributed trace IDs.
- **Kafka-UI**: Inspect message payloads and partition offsets for both `product-events` and `order-events` topics in real time at [http://localhost:8085](http://localhost:8085).
