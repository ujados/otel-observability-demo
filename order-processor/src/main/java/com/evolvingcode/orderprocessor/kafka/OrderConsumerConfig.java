package com.evolvingcode.orderprocessor.kafka;

import com.evolvingcode.orderprocessor.domain.OrderEntity;
import com.evolvingcode.orderprocessor.domain.OrderRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import io.opentelemetry.context.propagation.TextMapGetter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageHeaders;
import org.springframework.messaging.support.MessageBuilder;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/**
 * Binding funcional de Spring Cloud Stream: recibe del topic
 * "orders.created" y produce al topic "orders.processed" en una sola pieza.
 *
 * <h3>Propagación manual del contexto de tracing</h3>
 *
 * El producer de Spring Cloud Stream (en order-api) inyecta el header W3C
 * `traceparent` cuando se habilita
 * `spring.cloud.stream.kafka.binder.enable-observation`. El lado consumer no
 * lo extrae automáticamente al contexto OTel (probado con todas las flags
 * razonables en SB 4.0.6 / SC 2025.1.1). Lo hacemos a mano: extraemos del
 * header, activamos el contexto y todos los spans hijos heredan el trace_id.
 *
 * <h3>Inyección de errores controlados</h3>
 *
 * Para poder demostrar la pestaña Errors de Kibana APM y los dashboards de
 * excepciones, dos sentinelas en el payload disparan fallos deterministas:
 *
 * <ul>
 *   <li>{@code customerId == "FAIL"} → {@link BusinessProcessingException}
 *   (lógica de negocio rechaza la orden).</li>
 *   <li>{@code product == "DBERR"} → fuerza una constraint violation
 *   guardando {@code customerId = null} en la BBDD.</li>
 * </ul>
 *
 * Las excepciones se registran en el span actual con
 * {@code recordException()} y {@code setStatus(ERROR)} para que el processor
 * {@code elasticapm} del Collector las traduzca a documentos APM error.
 */
@Configuration
public class OrderConsumerConfig {

    private static final Logger log = LoggerFactory.getLogger(OrderConsumerConfig.class);

    private static final TextMapGetter<MessageHeaders> HEADER_GETTER = new TextMapGetter<>() {
        @Override
        public Iterable<String> keys(MessageHeaders carrier) {
            return carrier.keySet();
        }

        @Override
        public String get(MessageHeaders carrier, String key) {
            Object value = carrier == null ? null : carrier.get(key);
            return value == null ? null : value.toString();
        }
    };

    private final OrderRepository repository;
    private final OpenTelemetry openTelemetry;
    private final MeterRegistry meterRegistry;

    public OrderConsumerConfig(OrderRepository repository,
                               OpenTelemetry openTelemetry,
                               MeterRegistry meterRegistry) {
        this.repository = repository;
        this.openTelemetry = openTelemetry;
        this.meterRegistry = meterRegistry;
    }

    @Bean
    public Function<Message<OrderMessage>, Message<Map<String, Object>>> orderConsumer() {
        return inputMessage -> {
            Context extracted = openTelemetry.getPropagators()
                    .getTextMapPropagator()
                    .extract(Context.current(), inputMessage.getHeaders(), HEADER_GETTER);

            try (Scope ignored = extracted.makeCurrent()) {
                OrderMessage payload = inputMessage.getPayload();
                UUID orderId = payload.orderId();

                log.info("Processing order {} for customer {}", orderId, payload.customerId());

                try {
                    if ("FAIL".equals(payload.customerId())) {
                        throw new BusinessProcessingException(
                                "Order " + orderId + " rejected: customer FAIL is blocked");
                    }

                    String customerToPersist = "DBERR".equals(payload.product())
                            ? null   // viola la constraint NOT NULL → DataIntegrityViolationException
                            : payload.customerId();

                    OrderEntity entity = new OrderEntity(
                            orderId,
                            customerToPersist,
                            payload.product(),
                            payload.quantity(),
                            payload.amount(),
                            Instant.now()
                    );
                    repository.save(entity);
                    incrementOutcome("processed");

                    log.info("Order {} processed", orderId);

                    return MessageBuilder
                            .withPayload(Map.<String, Object>of(
                                    "orderId", orderId,
                                    "status", "PROCESSED",
                                    "processedAt", Instant.now().toString()))
                            .setHeader("orderId", orderId.toString())
                            .build();
                } catch (RuntimeException ex) {
                    Span span = Span.current();
                    span.recordException(ex);
                    span.setStatus(StatusCode.ERROR, ex.getClass().getSimpleName());
                    incrementOutcome(outcomeFor(ex));
                    log.error("Failed to process order {}: {}", orderId, ex.getMessage());
                    throw ex;
                }
            }
        };
    }

    private void incrementOutcome(String outcome) {
        Counter.builder("orders.processed.total")
                .description("Total number of orders processed by the consumer")
                .tag("outcome", outcome)
                .register(meterRegistry)
                .increment();
    }

    private static String outcomeFor(Throwable ex) {
        if (ex instanceof BusinessProcessingException) {
            return "business_rejected";
        }
        if (ex instanceof DataIntegrityViolationException) {
            return "db_constraint_violation";
        }
        return "server_error";
    }
}
