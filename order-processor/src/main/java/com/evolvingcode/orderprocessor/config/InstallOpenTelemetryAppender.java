package com.evolvingcode.orderprocessor.config;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.instrumentation.logback.appender.v1_0.OpenTelemetryAppender;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Conecta el appender de Logback de OTel al bean {@link OpenTelemetry}
 * auto-configurado por Spring Boot 4.
 *
 * <p>Las métricas runtime de la JVM (heap, GC, threads, CPU) las cubre
 * Micrometer — que viene con {@code spring-boot-starter-actuator} y que
 * el starter de OTel ya enchufa al SDK. Por eso ya no necesitamos la
 * librería {@code opentelemetry-runtime-telemetry-java17}.</p>
 *
 * <p>Lo único que sigue requiriendo cableo manual es el appender de
 * Logback: {@code spring-boot-starter-opentelemetry} no instala el
 * appender automáticamente, así que hay que llamar a
 * {@link OpenTelemetryAppender#install(OpenTelemetry)} en cuanto el
 * SDK está disponible.</p>
 *
 * <p>Solo se activa con el profile "otel". Sin él, la app arranca sin
 * intentar exportar nada.</p>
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
        log.info("OpenTelemetry Logback appender installed (SDK: {})",
                openTelemetry.getClass().getSimpleName());
    }
}
