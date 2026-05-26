package com.evolvingcode.orderapi.kafka;

import com.evolvingcode.orderapi.Order;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.Message;
import org.springframework.messaging.support.MessageBuilder;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;

import java.util.function.Supplier;

/**
 * Binding funcional de Spring Cloud Stream para publicar pedidos al topic
 * `orders.created`.
 *
 * En vez de usar {@code StreamBridge} (que es imperativo y requiere conocer
 * el nombre del binding como string), expone un {@link Supplier} declarativo
 * que el binder enchufa automáticamente al topic configurado en
 * application.yml. El controller HTTP empuja mensajes al {@link Sinks.Many}
 * y el supplier los emite al binder a través del Flux asociado.
 *
 * <h3>Por qué bindings funcionales y no StreamBridge</h3>
 *
 * <ul>
 *   <li>Toda la topología (qué entra, qué sale) está declarada en
 *       application.yml — más auditable.</li>
 *   <li>No hay strings mágicos del nombre del binding embebidos en el
 *       código.</li>
 *   <li>Es el modelo idiomático de Spring Cloud Stream 4.x.</li>
 * </ul>
 */
@Configuration
public class OrderPublisher {

    private static final Logger log = LoggerFactory.getLogger(OrderPublisher.class);

    private final Sinks.Many<Message<Order>> sink =
            Sinks.many().multicast().onBackpressureBuffer();

    /**
     * Expone el flujo al binder. Spring Cloud Stream lo conecta al binding
     * `orders-out-0` (sufijo automático sobre el nombre del bean), que en
     * application.yml está mapeado al topic `orders.created`.
     */
    @Bean
    public Supplier<Flux<Message<Order>>> orders() {
        return sink::asFlux;
    }

    /**
     * Empuja un pedido al sink. El controller llama aquí en respuesta a
     * un POST /orders. La emisión real al broker se hace asíncronamente
     * desde el binder.
     */
    public void publish(Order order) {
        Message<Order> message = MessageBuilder
                .withPayload(order)
                .setHeader("orderId", order.orderId().toString())
                .build();

        Sinks.EmitResult result = sink.tryEmitNext(message);
        if (result.isFailure()) {
            log.warn("Sink emit failure for order {} — result: {}", order.orderId(), result);
        }
    }
}
