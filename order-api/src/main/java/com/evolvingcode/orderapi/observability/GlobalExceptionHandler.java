package com.evolvingcode.orderapi.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Captura las excepciones del controller y registra la información en el span
 * actual antes de devolver la respuesta HTTP.
 *
 * Sin esto, los 400 generados por Spring (validación de payload, JSON ilegible)
 * no aparecen en la pestaña Errors de Kibana APM: el {@code DispatcherServlet}
 * resuelve la excepción internamente y el span de la transacción termina con
 * status OK.
 *
 * Llamando explícitamente a {@link Span#recordException(Throwable)} y
 * {@link Span#setStatus(StatusCode, String)} el processor {@code elasticapm}
 * del Collector emite el documento con {@code processor.event: error} y
 * {@code error.grouping_key} que Kibana necesita para agrupar.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private final MeterRegistry meterRegistry;

    public GlobalExceptionHandler(MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> handleValidation(MethodArgumentNotValidException ex) {
        Map<String, String> fieldErrors = ex.getBindingResult().getFieldErrors().stream()
                .collect(Collectors.toMap(
                        f -> f.getField(),
                        f -> f.getDefaultMessage() == null ? "invalid" : f.getDefaultMessage(),
                        (a, b) -> a
                ));

        recordOnSpan(ex);
        incrementOutcome("invalid_payload");
        log.warn("Validation failed: {}", fieldErrors);

        return ResponseEntity.badRequest().body(errorBody(HttpStatus.BAD_REQUEST, "Validation failed", fieldErrors));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> handleUnreadable(HttpMessageNotReadableException ex) {
        recordOnSpan(ex);
        incrementOutcome("malformed_json");
        log.warn("Malformed request payload: {}", ex.getMostSpecificCause().getMessage());
        return ResponseEntity.badRequest().body(errorBody(HttpStatus.BAD_REQUEST, "Malformed JSON payload", null));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleAny(Exception ex) {
        recordOnSpan(ex);
        incrementOutcome("server_error");
        log.error("Unhandled exception", ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(errorBody(HttpStatus.INTERNAL_SERVER_ERROR, ex.getClass().getSimpleName(), null));
    }

    private static void recordOnSpan(Throwable ex) {
        Span span = Span.current();
        span.recordException(ex);
        span.setStatus(StatusCode.ERROR, ex.getClass().getSimpleName());
    }

    private void incrementOutcome(String outcome) {
        Counter.builder("orders.created.total")
                .description("Total number of order create requests")
                .tag("outcome", outcome)
                .register(meterRegistry)
                .increment();
    }

    private static Map<String, Object> errorBody(HttpStatus status, String message, Map<String, String> details) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", Instant.now().toString());
        body.put("status", status.value());
        body.put("error", status.getReasonPhrase());
        body.put("message", message);
        if (details != null && !details.isEmpty()) {
            body.put("details", details);
        }
        return body;
    }
}
