package com.evolvingcode.orderapi.observability;

import io.opentelemetry.api.trace.Span;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Filtro de correlación para todas las peticiones HTTP entrantes.
 *
 * <p>Estrategia de resolución (en orden de precedencia):</p>
 * <ol>
 *   <li>traceId del span actual de OpenTelemetry (si el tracing está activo y el span es válido)</li>
 *   <li>Header X-Correlation-ID si está presente y tiene formato válido</li>
 *   <li>UUID nuevo generado al vuelo</li>
 * </ol>
 *
 * <p>El correlationId se guarda en el MDC bajo las claves "correlationId" y
 * "traceId", lo que lo hace aparecer automáticamente en el patrón de log de
 * cada request. El MDC se propaga a hilos async vía la integración nativa de
 * Spring Boot.</p>
 *
 * <p>El correlationId también se devuelve en la cabecera de respuesta para
 * que los clientes puedan referenciarlo. Si proviene del header (no de OTel),
 * se adjunta como atributo del span para correlar logs y trazas.</p>
 *
 * <p>Se ejecuta con la máxima prioridad para garantizar que el correlationId
 * está disponible para todos los filtros posteriores.</p>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CorrelationIdFilter implements Filter {

    private static final String CORRELATION_ID_HEADER_NAME = "X-Correlation-ID";
    private static final String MDC_CORRELATION_ID_KEY = "correlationId";
    private static final String MDC_TRACE_ID_KEY = "traceId";
    private static final String SPAN_ATTR_KEY = "correlation.id";

    private static final Pattern UUID_PATTERN = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
    );
    private static final Pattern OTEL_TRACE_ID_PATTERN = Pattern.compile(
            "^[0-9a-fA-F]{32}$"
    );

    private static final Predicate<String> isValidUuid = id -> UUID_PATTERN.matcher(id).matches();
    private static final Predicate<String> isValidOtelTraceId = id -> OTEL_TRACE_ID_PATTERN.matcher(id).matches();

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {

        var httpRequest = (HttpServletRequest) request;
        var httpResponse = (HttpServletResponse) response;

        String correlationId = resolveCorrelationId(httpRequest);
        enrichContext(correlationId, httpResponse);

        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(MDC_CORRELATION_ID_KEY);
            MDC.remove(MDC_TRACE_ID_KEY);
        }
    }

    private String resolveCorrelationId(HttpServletRequest request) {
        return extractFromOpenTelemetrySpan()
                .or(() -> extractFromHeader(request))
                .orElseGet(() -> UUID.randomUUID().toString());
    }

    private Optional<String> extractFromOpenTelemetrySpan() {
        return Optional.ofNullable(Span.current())
                .filter(span -> span.getSpanContext().isValid())
                .map(span -> span.getSpanContext().getTraceId())
                .filter(isValidOtelTraceId);
    }

    private Optional<String> extractFromHeader(HttpServletRequest request) {
        return Optional.ofNullable(request.getHeader(CORRELATION_ID_HEADER_NAME))
                .filter(Predicate.not(String::isEmpty))
                .filter(id -> isValidUuid.test(id) || isValidOtelTraceId.test(id));
    }

    private void enrichContext(String correlationId, HttpServletResponse response) {
        MDC.put(MDC_CORRELATION_ID_KEY, correlationId);
        MDC.put(MDC_TRACE_ID_KEY, correlationId);
        response.setHeader(CORRELATION_ID_HEADER_NAME, correlationId);
        attachToOpenTelemetrySpanIfNeeded(correlationId);
    }

    private void attachToOpenTelemetrySpanIfNeeded(String correlationId) {
        // Solo lo adjuntamos como atributo si NO viene del propio span (para no duplicar).
        boolean comesFromSpan = extractFromOpenTelemetrySpan()
                .filter(traceId -> traceId.equals(correlationId))
                .isPresent();
        if (!comesFromSpan) {
            Optional.ofNullable(Span.current())
                    .filter(span -> span.getSpanContext().isValid())
                    .ifPresent(span -> span.setAttribute(SPAN_ATTR_KEY, correlationId));
        }
    }
}
