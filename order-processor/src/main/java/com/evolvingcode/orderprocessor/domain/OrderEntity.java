package com.evolvingcode.orderprocessor.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "orders")
public class OrderEntity {

    @Id
    private UUID orderId;

    @Column(nullable = false)
    private String customerId;

    private String product;
    private Integer quantity;
    private BigDecimal amount;

    @Column(nullable = false)
    private Instant processedAt;

    protected OrderEntity() { }

    public OrderEntity(UUID orderId, String customerId, String product,
                       Integer quantity, BigDecimal amount, Instant processedAt) {
        this.orderId = orderId;
        this.customerId = customerId;
        this.product = product;
        this.quantity = quantity;
        this.amount = amount;
        this.processedAt = processedAt;
    }

    public UUID getOrderId() { return orderId; }
    public String getCustomerId() { return customerId; }
    public String getProduct() { return product; }
    public Integer getQuantity() { return quantity; }
    public BigDecimal getAmount() { return amount; }
    public Instant getProcessedAt() { return processedAt; }
}
