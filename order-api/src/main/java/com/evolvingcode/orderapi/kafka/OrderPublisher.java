package com.evolvingcode.orderapi.kafka;

import com.evolvingcode.orderapi.Order;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.stream.function.StreamBridge;
import org.springframework.messaging.Message;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.stereotype.Component;

/**
 * Publica eventos de pedido a Kafka usando StreamBridge.
 *
 * StreamBridge es la forma idiomática de publicar a un binding de Spring Cloud
 * Stream cuando el origen del mensaje no es una Function reactiva sino un
 * endpoint HTTP. Internamente resuelve el binding "orders-out-0" contra la
 * configuración del application.yml y enruta el mensaje al topic correspondiente.
 *
 * El binder de Kafka inyecta automáticamente los headers de propagación de OTel
 * en el mensaje, así que la traza HTTP se enlaza con la traza del consumer
 * sin que el código tenga que hacer nada al respecto.
 */
@Component
public class OrderPublisher {

    private static final Logger log = LoggerFactory.getLogger(OrderPublisher.class);
    private static final String BINDING = "orders-out-0";

    private final StreamBridge streamBridge;

    public OrderPublisher(StreamBridge streamBridge) {
        this.streamBridge = streamBridge;
    }

    public void publish(Order order) {
        Message<Order> message = MessageBuilder
                .withPayload(order)
                .setHeader("orderId", order.orderId().toString())
                .build();

        boolean sent = streamBridge.send(BINDING, message);
        if (!sent) {
            log.warn("StreamBridge.send returned false for order {}", order.orderId());
        }
    }
}
