package com.evolvingcode.orderapi.config;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.instrumentation.logback.appender.v1_0.OpenTelemetryAppender;
import io.opentelemetry.instrumentation.runtimemetrics.java17.RuntimeMetrics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Instala el appender de Logback de OpenTelemetry y las métricas runtime de la JVM
 * encima del bean {@link OpenTelemetry} auto-configurado por Spring Boot 4.
 *
 * <p>Usa {@link ObjectProvider} en vez de {@code @ConditionalOnBean} porque el
 * component scan se evalúa antes que la auto-configuración, así que el bean
 * {@code OpenTelemetrySdk} todavía no existe cuando Spring decide si registrar
 * los {@code @Component}.</p>
 *
 * <p>Spring Boot 4 auto-configura el SDK de OpenTelemetry (trazas, métricas, logs)
 * a través de {@code spring-boot-starter-opentelemetry}. Solo nos quedan dos
 * cosas que hacer manualmente:</p>
 * <ul>
 *   <li>Instalar el appender de Logback para que los logs lleven trace_id y span_id.</li>
 *   <li>Registrar las métricas runtime de la JVM con convenciones semánticas de OTel
 *       (jvm.memory.limit, jvm.cpu.recent_utilization, jvm.thread.count).</li>
 * </ul>
 *
 * <p>Solo se activa con el profile "otel". El compose lo activa vía
 * {@code SPRING_PROFILES_INCLUDE=otel}. Sin él, la app arranca sin intentar
 * exportar nada.</p>
 */
@Component
@Profile("otel")
class InstallOpenTelemetryAppender {

    private static final Logger log = LoggerFactory.getLogger(InstallOpenTelemetryAppender.class);

    private final ObjectProvider<OpenTelemetry> openTelemetryProvider;

    InstallOpenTelemetryAppender(ObjectProvider<OpenTelemetry> openTelemetryProvider) {
        this.openTelemetryProvider = openTelemetryProvider;
    }

    @EventListener(ApplicationReadyEvent.class)
    void install() {
        OpenTelemetry openTelemetry = openTelemetryProvider.getIfAvailable();
        if (openTelemetry == null) {
            log.debug("No OpenTelemetry bean found - skipping Logback appender installation");
            return;
        }

        OpenTelemetryAppender.install(openTelemetry);
        RuntimeMetrics.create(openTelemetry);
        log.info("OpenTelemetry Logback appender and JVM runtime metrics installed (SDK: {})",
                openTelemetry.getClass().getSimpleName());
    }
}
