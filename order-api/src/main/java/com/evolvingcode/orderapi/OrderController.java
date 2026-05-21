package com.evolvingcode.orderapi;

import com.evolvingcode.orderapi.kafka.OrderPublisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/orders")
public class OrderController {

    private static final Logger log = LoggerFactory.getLogger(OrderController.class);

    private final OrderPublisher orderPublisher;

    public OrderController(OrderPublisher orderPublisher) {
        this.orderPublisher = orderPublisher;
    }

    @PostMapping
    public Map<String, Object> create(@RequestBody CreateOrderRequest request) {
        UUID orderId = UUID.randomUUID();
        Order order = new Order(
                orderId,
                request.customerId(),
                request.product(),
                request.quantity(),
                request.amount()
        );

        log.info("Received order {} for customer {}", orderId, request.customerId());

        orderPublisher.publish(order);

        return Map.of("orderId", orderId, "status", "ACCEPTED");
    }

    public record CreateOrderRequest(
            String customerId,
            String product,
            Integer quantity,
            BigDecimal amount
    ) { }
}
