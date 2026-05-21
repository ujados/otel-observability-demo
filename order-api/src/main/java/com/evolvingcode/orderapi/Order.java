package com.evolvingcode.orderapi;

import java.math.BigDecimal;
import java.util.UUID;

public record Order(
        UUID orderId,
        String customerId,
        String product,
        Integer quantity,
        BigDecimal amount
) { }
