package com.evolvingcode.orderprocessor.kafka;

/**
 * Excepción de dominio para rechazar mensajes que violan reglas de negocio.
 * Marcada como {@code RuntimeException} para que se propague fuera del
 * {@code Function} de SCS — el binder Kafka la verá como fallo y aplicará la
 * política de reintentos / DLQ configurada.
 */
public class BusinessProcessingException extends RuntimeException {
    public BusinessProcessingException(String message) {
        super(message);
    }
}
