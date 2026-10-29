package dev.project.productservice.service;

import dev.project.productservice.dto.ProductRequest;
import dev.project.productservice.dto.ProductResponse;
import dev.project.productservice.dto.UpdateProductRequest;
import dev.project.productservice.entity.CategoryEntity;
import dev.project.productservice.entity.ProductEntity;
import dev.project.productservice.event.ProductEvent;
import dev.project.productservice.exception.ProductAlreadyExistsException;
import dev.project.productservice.exception.ResourceNotFoundException;
import dev.project.productservice.producer.ProductEventProducer;
import dev.project.productservice.repository.CategoryRepository;
import dev.project.productservice.repository.ProductRepository;
import jakarta.transaction.Transactional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.Caching;
import org.springframework.stereotype.Service;

import java.util.List;

@Slf4j
@Service
public class ProductService {

    private final ProductRepository productRepository;
    private final CategoryRepository categoryRepository;
    private final ProductEventProducer productEventProducer;

    public ProductService(ProductRepository productRepository,
                          CategoryRepository categoryRepository,
                          ProductEventProducer productEventProducer) {
        this.productRepository = productRepository;
        this.categoryRepository = categoryRepository;
        this.productEventProducer = productEventProducer;
    }

    @Transactional
    @CacheEvict(value = "productList", allEntries = true)
    public ProductResponse createProduct(ProductRequest request) {
        if (productRepository.existsByName(request.name()))
            throw new ProductAlreadyExistsException("Product with name '" + request.name() + "' already exists");

        CategoryEntity categoryEntity = categoryRepository.findById(request.categoryId()).orElseThrow(() ->
                new ResourceNotFoundException("Category not found with ID: " + request.categoryId()));

        ProductEntity entity = mapToProductEntity(request, categoryEntity);
        ProductEntity saved = productRepository.save(entity);

        ProductEvent event = buildCreateEvent(saved, request.stockQuantity());
        productEventProducer.publishEvent(event);

        log.info("Created product with ID: {}. Evicted productList cache.", saved.getId());
        return mapToProductResponse(saved);
    }

    @Cacheable(value = "products", key = "#id")
    public ProductResponse getProductById(Long id) {
        log.info("Fetching product from PostgreSQL (Cache Miss) for ID: {}", id);
        ProductEntity entity = productRepository.findById(id).orElseThrow(() ->
                new ResourceNotFoundException("Product not found with ID: " + id)
        );
        return mapToProductResponse(entity);
    }

    @Cacheable(value = "productList", key = "'all'")
    public List<ProductResponse> listProduct() {
        log.info("Fetching all products from PostgreSQL (Cache Miss)");
        return productRepository.findAll()
                .stream()
                .map(this::mapToProductResponse)
                .toList();
    }

    @Transactional
    @Caching(evict = {
            @CacheEvict(value = "products", key = "#id"),
            @CacheEvict(value = "productList", allEntries = true)
    })
    public ProductResponse updateProduct(Long id, UpdateProductRequest request) {
        ProductEntity productEntity = productRepository.findById(id).orElseThrow(() ->
                new ResourceNotFoundException("Product not found with ID: " + id)
        );

        if (request.name() != null) productEntity.setName(request.name());
        if (request.description() != null) productEntity.setDescription(request.description());
        if (request.price() != null) productEntity.setPrice(request.price());

        if (request.categoryId() != null) {
            CategoryEntity categoryEntity = categoryRepository.findById(request.categoryId()).orElseThrow(() ->
                    new ResourceNotFoundException("Category not found with ID: " + request.categoryId()));
            productEntity.setCategoryEntity(categoryEntity);
        }

        ProductEntity entity = productRepository.save(productEntity);
        ProductEvent event = buildUpdateEvent(entity);
        productEventProducer.publishEvent(event);

        log.info("Updated product with ID: {}. Evicted 'products::{}' and 'productList' caches.", id, id);
        return mapToProductResponse(entity);
    }

    @Transactional
    @Caching(evict = {
            @CacheEvict(value = "products", key = "#id"),
            @CacheEvict(value = "productList", allEntries = true)
    })
    public void deleteProduct(Long id) {
        ProductEntity productEntity = productRepository.findById(id).orElseThrow(() ->
                new ResourceNotFoundException("Product not found with ID: " + id)
        );

        ProductEvent event = buildDeleteEvent(productEntity);
        productRepository.delete(productEntity);
        productEventProducer.publishEvent(event);

        log.info("Deleted product with ID: {}. Evicted 'products::{}' and 'productList' caches.", id, id);
    }

    private ProductEvent buildDeleteEvent(ProductEntity product) {
        return ProductEvent.builder()
                .id(product.getId())
                .eventType(ProductEvent.EventType.DELETED)
                .build();
    }

    private ProductEvent buildUpdateEvent(ProductEntity product) {
        return ProductEvent.builder()
                .id(product.getId())
                .name(product.getName())
                .description(product.getDescription())
                .price(product.getPrice())
                .categoryId(product.getCategoryEntity().getId())
                .categoryName(product.getCategoryEntity().getName())
                .eventType(ProductEvent.EventType.UPDATED)
                .build();
    }

    private ProductEvent buildCreateEvent(ProductEntity product, Integer stock) {
        return ProductEvent.builder()
                .id(product.getId())
                .name(product.getName())
                .description(product.getDescription())
                .price(product.getPrice())
                .stockQuantity(stock)
                .categoryId(product.getCategoryEntity().getId())
                .categoryName(product.getCategoryEntity().getName())
                .eventType(ProductEvent.EventType.CREATED)
                .build();
    }

    private ProductEntity mapToProductEntity(ProductRequest request, CategoryEntity categoryEntity) {
        return ProductEntity.builder()
                .name(request.name())
                .description(request.description())
                .price(request.price())
                .categoryEntity(categoryEntity)
                .build();
    }

    private ProductResponse mapToProductResponse(ProductEntity product) {
        return ProductResponse.builder()
                .id(product.getId())
                .name(product.getName())
                .description(product.getDescription())
                .price(product.getPrice())
                .categoryId(product.getCategoryEntity().getId())
                .categoryName(product.getCategoryEntity().getName())
                .build();
    }
}
