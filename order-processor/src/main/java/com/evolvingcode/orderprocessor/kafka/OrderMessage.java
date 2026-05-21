package com.evolvingcode.orderprocessor.kafka;

import java.math.BigDecimal;
import java.util.UUID;

public record OrderMessage(
        UUID orderId,
        String customerId,
        String product,
        Integer quantity,
        BigDecimal amount
) { }
