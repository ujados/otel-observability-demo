package com.evolvingcode.orderprocessor.config;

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
