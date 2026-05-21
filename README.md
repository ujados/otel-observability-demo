# otel-observability-demo

Proyecto base para la serie de observabilidad de [Evolving Code](https://evolving-code.com).

Dos servicios Spring Boot 4 conectados por Kafka vía Spring Cloud Stream, instrumentados con la **integración nativa de OpenTelemetry** que llega con Spring Boot 4. Sin Java agent, sin piezas externas atadas con cinta adhesiva.

Acompaña a los posts:

- [Observabilidad y OpenTelemetry: las bases](https://evolving-code.com/es/article/observability-and-opentelemetry)
- [Spring Boot 4 + OpenTelemetry: del Java agent a la integración nativa](https://evolving-code.com/es/article/spring-boot-opentelemetry-kafka-elk)

## Arquitectura

```
   POST /orders          orders.created       orders.processed
HTTP ─────────► order-api ──────────► order-processor ──────────►
                                              │
                                              ▼
                                         PostgreSQL
```

Las dos apps exportan vía OTLP/HTTP al **OpenTelemetry Collector**. En el **Post 1** el Collector simplemente imprime las señales por consola. En el **Post 2** cambiamos sólo la sección `exporters` del config del Collector (en realidad, lo reemplazamos por el EDOT Collector), sin tocar nada del código de las aplicaciones.

## Stack

**App y mensajería**

- Java 25
- Spring Boot 4.0.6
- Spring Cloud Stream + Kafka binder (modelo funcional)
- `spring-boot-starter-opentelemetry` (integración nativa, sin Java agent)
- Apache Kafka 4.0 vía Confluent Platform 8.0 (KRaft, sin Zookeeper)
- PostgreSQL 18
- Virtual threads activados

**Pipeline OTel del Post 1**

- OpenTelemetry Collector (contrib) 0.151

**Pipeline OTel del Post 2 (ELK)**

- Elasticsearch 9.3.4
- Kibana 9.3.4
- EDOT Collector 9.3.4 (Elastic Distribution of OpenTelemetry, parte de elastic-agent)

## Cómo arrancarlo

### Post 1 — solo el Collector vanilla, telemetría a consola

```bash
docker compose up --build
```

La primera vez tardará un buen rato (descarga imágenes, compila las dos apps).

Cuando todo esté arriba (Kafka tarda unos segundos en estar healthy), en `docker compose logs -f otel-collector` deberías ver las señales pasando por el Collector vanilla impresas como texto.

### Post 2 — el stack ELK completo

```bash
cp elk/.env.example .env
docker compose -f docker-compose.yml -f docker-compose.elk.yml up --build
```

Este override añade Elasticsearch + Kibana al stack y **reemplaza** el Collector vanilla del Post 1 por el EDOT Collector (la distribución de OpenTelemetry de Elastic).

Cuando todo esté arriba (Elasticsearch + Kibana tardan ~1 min la primera vez):

- Kibana: <http://localhost:5601>
- Elasticsearch: <http://localhost:9200>
- **Login del demo**: usuario `admin`, contraseña `password`

Una vez dentro, ve a **Observability → APM** y los servicios `order-api` y `order-processor` aparecen solos. Click en un servicio, click en una transacción, click en una sample trace y se ve el waterfall completo cruzando ambas JVMs.

### Generar tráfico

Independientemente de qué stack estés usando, manda peticiones al API:

```bash
curl -X POST http://localhost:8080/orders \
  -H "Content-Type: application/json" \
  -d '{
    "customerId": "cust-001",
    "product": "Laptop",
    "quantity": 1,
    "amount": 1299.99
  }'
```

## Qué deberías ver

### Con el stack del Post 1

```bash
docker compose logs -f otel-collector
```

- **Una traza distribuida** que arranca en el `http post /orders`, salta a Kafka, llega al processor, escribe en Postgres y publica el evento `orders.processed`. Los spans del producer y del consumer comparten el mismo `trace_id`.
- **Métricas** de las dos JVM (`jvm.memory.*`, `jvm.cpu.*`, `jvm.thread.count`) y del cliente Kafka.
- **Logs** de las dos apps con `trace_id` y `span_id` correlacionados.

### Con el stack del Post 2 (ELK)

Abre Kibana en <http://localhost:5601>:

- **Observability → APM**: los dos servicios con latencias, throughput, top errores y drilldown a un trace concreto.
- **Discover** sobre `traces-*`: traces crudos con todos los atributos OTel.
- **Discover** sobre `logs-*`: logs con `trace_id` y `span_id` para correlacionar con traces.
- **Discover** sobre `metrics-*`: métricas crudas (las directas de las apps) y agregadas (las que el connector `elasticapm` genera a partir de los traces y que rellenan la pestaña APM Metrics).

## Configuración crítica (aprendida a base de tropiezos)

Hay algunos detalles que no son obvios y que cuesta horas si no los conoces. Si vas a partir de este demo, esto es lo que NO está en la documentación oficial:

### 1. Alinear versiones de OTel

Spring Boot 4.0.6 trae `opentelemetry-api 1.55.0`. Las librerías de instrumentación (logback appender, runtime telemetry) en versión `2.27.0-alpha` esperan `1.61.0`. Sin alinear: `NoSuchMethodError` en `GlobalOpenTelemetry.getOrNoop()`.

Solución: importar el BOM de instrumentación en el `dependencyManagement` antes que `spring-cloud-dependencies`:

```xml
<dependency>
  <groupId>io.opentelemetry.instrumentation</groupId>
  <artifactId>opentelemetry-instrumentation-bom-alpha</artifactId>
  <version>2.27.0-alpha</version>
  <type>pom</type>
  <scope>import</scope>
</dependency>
```

### 2. Habilitar observation en el binder de Kafka (producer-side)

Sin esto, el producer NO inyecta el header W3C `traceparent` en los mensajes Kafka:

```yaml
spring:
  cloud:
    stream:
      kafka:
        binder:
          enable-observation: true
```

### 3. Extraer el contexto a mano en el consumer (consumer-side)

En `spring-cloud 2025.1.1`, el consumer-side de SCS Kafka NO extrae el `traceparent` del mensaje al contexto OTel automáticamente, pese a varias flags relacionadas. La traza se rompe a la entrada del consumer.

Hasta que se solucione upstream, la salida es extraer el contexto a mano dentro del Function (`OrderConsumerConfig.java` lo hace).

### 4. `network.host: 0.0.0.0` en Elasticsearch

ES 9.x por defecto solo escucha en `localhost` del contenedor. Sin esto, Kibana y el Collector no se pueden conectar a ES desde otros contenedores de la misma red Docker.

## El truco del profile `otel`

La exportación OTLP está **desactivada por defecto** en `application.yml`. Solo se activa cuando incluimos el profile `otel`, lo que hacemos vía variable de entorno en el `docker-compose.yml`:

```yaml
environment:
  SPRING_PROFILES_INCLUDE: otel
```

Esto te permite arrancar la app en local **sin Collector** y sin que aparezcan errores de conexión cada segundo. Cuando quieres observabilidad, activas el profile.

## Estructura

```
.
├── docker-compose.yml              ← stack base (Post 1)
├── docker-compose.elk.yml          ← override con ELK (Post 2)
├── otel-collector-config.yaml      ← config Collector vanilla (Post 1)
├── elk/
│   ├── .env.example                ← credenciales del demo
│   ├── elasticsearch/
│   │   ├── elasticsearch.yml
│   │   └── setup-security.sh       ← crea usuario admin
│   ├── kibana/
│   │   ├── kibana.yml
│   │   └── setup.sh                ← crea data views
│   └── otel-collector/
│       └── otel-collector-config.yaml   ← config EDOT con elasticapm
├── order-api/
│   ├── Dockerfile
│   ├── pom.xml
│   └── src/main/
│       ├── java/.../
│       │   ├── OrderApiApplication.java
│       │   ├── OrderController.java
│       │   ├── Order.java
│       │   ├── kafka/
│       │   │   └── OrderPublisher.java        ← StreamBridge para Cloud Stream
│       │   ├── observability/
│       │   │   └── CorrelationIdFilter.java   ← trace_id OTel → header → UUID
│       │   └── config/
│       │       └── InstallOpenTelemetryAppender.java   ← bridge Logback → OTel + RuntimeMetrics
│       └── resources/
│           ├── application.yml          ← OTLP off
│           ├── application-otel.yml     ← OTLP on (profile "otel")
│           └── logback-spring.xml       ← OTel appender condicional
└── order-processor/
    └── (misma estructura, con Function consumer + JPA + extracción manual de trace context)
```

## Lo que cambia entre Post 1 y Post 2

Comparando los dos comandos de arranque, la diferencia es que el Post 2 añade Elasticsearch + Kibana y reemplaza el Collector vanilla por el EDOT Collector. **Las dos apps no cambian en absoluto**: siguen exportando OTLP a `otel-collector:4317`. Lo único que cambia es qué hay detrás de ese hostname.

Esa es la promesa de OpenTelemetry: instrumentas una vez, eliges backend después.
