package com.evolvingcode.orderprocessor.kafka;

import com.evolvingcode.orderprocessor.domain.OrderEntity;
import com.evolvingcode.orderprocessor.domain.OrderRepository;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import io.opentelemetry.context.propagation.TextMapGetter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.stream.function.StreamBridge;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageHeaders;
import org.springframework.messaging.support.MessageBuilder;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Consumer funcional de Spring Cloud Stream.
 *
 * Recibe el pedido del topic "orders.created", lo persiste en Postgres y
 * publica un evento de procesado al topic "orders.processed".
 *
 * <h3>Propagación manual del contexto de tracing</h3>
 *
 * El producer de Spring Cloud Stream (en order-api) inyecta el header W3C
 * `traceparent` en el mensaje Kafka cuando se habilita
 * `spring.cloud.stream.kafka.binder.enable-observation`. Sin embargo, en
 * Spring Boot 4.0.6 + Spring Cloud 2025.1.1, el lado consumer NO extrae ese
 * header al contexto OTel automáticamente — pese a las flags
 * `spring.cloud.function.observation-enabled`,
 * `bindings.<x>.consumer.observation-enabled`, etc.
 *
 * Consecuencia: si no hacemos nada, cada mensaje arranca una traza nueva en
 * el consumer y se pierde la correlación distribuida.
 *
 * Solución temporal: extraer el contexto a mano del header `traceparent` y
 * activarlo con `Scope` antes de procesar. Los spans que se creen dentro de
 * ese scope (JPA, streamBridge, kafka producer del siguiente topic) heredan
 * el trace_id correcto del producer.
 *
 * Cuando esta carencia se solucione upstream, este bloque se podrá retirar.
 */
@Configuration
public class OrderConsumerConfig {

    private static final Logger log = LoggerFactory.getLogger(OrderConsumerConfig.class);
    private static final String OUTPUT_BINDING = "ordersProcessed-out-0";

    /**
     * Adaptador que enseña al propagador OTel a leer headers de un
     * {@link MessageHeaders} de Spring. OTel viene preparado para leer de
     * mapas HTTP-like; aquí mapeamos a la abstracción de Spring Messaging.
     */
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
    private final StreamBridge streamBridge;
    private final OpenTelemetry openTelemetry;

    public OrderConsumerConfig(OrderRepository repository,
                               StreamBridge streamBridge,
                               OpenTelemetry openTelemetry) {
        this.repository = repository;
        this.streamBridge = streamBridge;
        this.openTelemetry = openTelemetry;
    }

    @Bean
    public Consumer<Message<OrderMessage>> orderConsumer() {
        return message -> {
            // Extraemos el W3C `traceparent` del header del mensaje y lo
            // activamos como contexto actual. Todos los spans que se creen
            // dentro del try-with-resources lo usan como parent.
            Context extracted = openTelemetry.getPropagators()
                    .getTextMapPropagator()
                    .extract(Context.current(), message.getHeaders(), HEADER_GETTER);

            try (Scope ignored = extracted.makeCurrent()) {
                OrderMessage payload = message.getPayload();
                UUID orderId = payload.orderId();

                log.info("Processing order {} for customer {}", orderId, payload.customerId());

                // (Si hace falta debug del contexto activo aquí:
                //  Span.current().getSpanContext().getTraceId() devuelve el trace_id heredado.)

                OrderEntity entity = new OrderEntity(
                        orderId,
                        payload.customerId(),
                        payload.product(),
                        payload.quantity(),
                        payload.amount(),
                        Instant.now()
                );
                repository.save(entity);

                Message<Map<String, Object>> processedEvent = MessageBuilder
                        .withPayload(Map.<String, Object>of(
                                "orderId", orderId,
                                "status", "PROCESSED",
                                "processedAt", Instant.now().toString()))
                        .setHeader("orderId", orderId.toString())
                        .build();
                streamBridge.send(OUTPUT_BINDING, processedEvent);

                log.info("Order {} processed", orderId);
            }
        };
    }
}
