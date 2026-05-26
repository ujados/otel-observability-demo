package com.evolvingcode.orderapi;

import com.evolvingcode.orderapi.kafka.OrderPublisher;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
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
    private final MeterRegistry meterRegistry;

    public OrderController(OrderPublisher orderPublisher, MeterRegistry meterRegistry) {
        this.orderPublisher = orderPublisher;
        this.meterRegistry = meterRegistry;
    }

    @PostMapping
    public Map<String, Object> create(@Valid @RequestBody CreateOrderRequest request) {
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

        // Métrica de negocio: contador de pedidos creados con etiqueta del
        // outcome. Convive con las métricas runtime (JVM, Kafka client) que
        // emite Micrometer por defecto — el mapeo Micrometer → OTel del
        // Collector la trata igual y aparece como gauge/counter en Kibana.
        Counter.builder("orders.created.total")
                .description("Total number of order create requests")
                .tag("outcome", "accepted")
                .register(meterRegistry)
                .increment();

        return Map.of("orderId", orderId, "status", "ACCEPTED");
    }

    public record CreateOrderRequest(
            @NotBlank(message = "customerId is required")
            String customerId,

            @NotBlank(message = "product is required")
            String product,

            @NotNull(message = "quantity is required")
            @Positive(message = "quantity must be positive")
            Integer quantity,

            @NotNull(message = "amount is required")
            @Positive(message = "amount must be positive")
            BigDecimal amount
    ) { }
}
