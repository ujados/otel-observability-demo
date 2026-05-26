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

- Elasticsearch 9.4.1
- Kibana 9.4.1
- EDOT Collector 9.4.1 (Elastic Distribution of OpenTelemetry, parte de elastic-agent)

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

### Alternativa — el stack Grafana (mismas apps, otro backend)

```bash
docker compose -f docker-compose.yml -f docker-compose.grafana.yml up --build
```

Las apps Java **no cambian una sola línea**. Lo único que cambia es la configuración del Collector, que en lugar de exportar a Elasticsearch exporta a Tempo (trazas), Loki (logs) y Prometheus (métricas). Es la prueba real de la portabilidad de OpenTelemetry.

- Grafana: <http://localhost:3000> (sin login — anonymous Admin)
- Tempo API: <http://localhost:3200>
- Loki API: <http://localhost:3100>
- Prometheus: <http://localhost:9090>

Mutuamente excluyente con el override de ELK — no levantar ambos a la vez, chocan en los puertos OTLP del Collector (4317/4318).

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

## Cómo acceder a las señales

Las tres señales (trazas, logs, métricas) están disponibles en ambos stacks. Esta sección es una guía paso a paso de **dónde mirar cada cosa** según el stack que tengas levantado.

### Stack del Post 1 (Collector vanilla)

Sin backend persistente. Las señales se imprimen como texto en stdout del Collector:

```bash
docker compose logs -f otel-collector
```

Útil para validar que la instrumentación funciona pero **no es navegable**. Pasa a uno de los otros dos stacks para tener UI.

### Stack ELK — acceder desde Kibana (<http://localhost:5601>, admin/password)

#### Trazas
- **Observability → APM → Service Inventory**. Aparecen `order-api` y `order-processor` con latencia, throughput y % de errores.
- Click en un servicio → **Transactions** → click en una transaction → en "Trace sample" se ve el **waterfall cross-service** completo (HTTP + Kafka producer + Kafka consumer + JPA).
- **Service Map** (requiere Platinum trial): grafo de servicios automático.
- Búsqueda libre: **Discover** con data view `traces-*` y query KQL, por ejemplo `resource.attributes.service.name:"order-processor"`.

#### Logs
- Dentro del trace sample (paso anterior): pestaña **Logs** → ves todos los logs del trace correlacionados por `trace_id`, cruzando los dos servicios.
- Búsqueda libre: **Discover** con data view `logs-*` → query KQL como `severity_text:"ERROR" and resource.attributes.service.name:"order-processor"`.
- Auto-clasificación: **Logs → Logs Anomalies / Logs Categories**.

#### Métricas
- Dentro de un servicio APM: pestaña **Metrics** → JVM heap, Non-Heap (por pool), CPU, threads, classes loaded.
- Vista cruda: **Discover** con data view `metrics-*` → filtros típicos:
  - `data_stream.dataset:"postgresql.collector.otel"` → métricas Postgres
  - `data_stream.dataset:"docker.container.otel"` → métricas de containers
  - Cualquier `metrics.jvm.*`, `metrics.kafka.producer.*`, `metrics.orders.*` (negocio)

#### Errores
- **APM → Errors tab** dentro de cada servicio: errores agrupados por tipo de excepción con stack trace y enlace a la trace que los originó.

#### Dashboards custom pre-provisionados
- **Dashboards** (icono de los cuadritos) → carpeta sin nombre, dos dashboards:
  - **OTel Demo — Infra (Postgres + Kafka)**: backends, commits, blocks read, DB size, producer rate, consumer lag.
  - **OTel Demo — Errors & Exceptions**: total errors, error rate %, top exception types, error logs stream.

### Stack Grafana — acceder desde Grafana (<http://localhost:3000>, sin login)

#### Trazas

Tres caminos según lo que quieras:

- **Explore → datasource Tempo** (selector arriba a la izquierda):
  - "Search" → builder visual con filtros por servicio, duration, status
  - "TraceQL" → query manual, por ejemplo `{ resource.service.name = "order-api" }`
  - "Service Graph" → equivalente al Service Map de Kibana (gratis, sin licencia).
- **Drilldown → Traces** (sidebar): exploración auto-generada estilo Service inventory, con tabs Breakdown / Service structure / Comparison / Traces. Equivalente al Service Inventory de Kibana APM.
- **Dashboards → OTel Demo → APM**: panel "Recent traces" arriba, click en un Trace ID abre el waterfall en Explore.

#### Logs

- **Explore → datasource Loki** → query LogQL:
  - `{service_name="order-processor"}` — todos los logs del servicio.
  - `{service_name=~".+"} | severity_text="ERROR"` — solo errores.
  - `{service_name="order-processor"} |= "Failed"` — substring search.
- **Drilldown → Logs** (sidebar): exploración auto-generada con detección de patterns y agrupación por service.
- Desde una traza: en la vista del waterfall, botón **"Logs for this span"** → abre Loki filtrado por `trace_id`.

#### Métricas

- **Explore → datasource Prometheus** → PromQL:
  - `jvm_memory_used_bytes{service_name="order-api", area="heap"}`
  - `rate(orders_created_total[1m])` — métrica de negocio
  - `postgresql_backends`
  - `histogram_quantile(0.99, sum by (service, le) (rate(traces_spanmetrics_latency_bucket[5m])))` — p99 latencia derivada de spans.
- **Drilldown → Metrics** (sidebar): exploración auto-generada con paneles por métrica, filtro OTel experience.

#### Errores

- **Dashboards → OTel Demo → Errors & Exceptions**: total errors, error rate % por servicio, errores por span, log heatmap, latest error logs con stack traces completos.
- También en **Drilldown → Traces** marcando filtro `status_code = STATUS_CODE_ERROR`.

#### Dashboards custom pre-provisionados
- **Dashboards → carpeta OTel Demo**:
  - **APM (JVM + transactions)**: trazas recientes, request rate, p99 latency, error rate, JVM heap, threads, business outcomes.
  - **Errors & Exceptions**: como se describe arriba.
  - **Infra (Postgres + Kafka)**: equivalente al de Kibana.

### Correlación cross-señal

Esto es lo que hace que la observabilidad sea útil — saltar entre las tres señales sin perder contexto:

- **Trace → Logs**:
  - Kibana: tab "Logs" dentro del trace sample.
  - Grafana: derivedFields configurados, "Logs for this span" desde el waterfall.
- **Trace → Métricas**:
  - Kibana: pestaña "Metrics" del servicio.
  - Grafana: exemplars en Prometheus + Service Graph push'a métricas pre-agregadas desde traces.
- **Log → Trace**:
  - Kibana: link en el campo `trace.id` al APM trace view.
  - Grafana: campo `trace_id` del log es clickable → abre Tempo waterfall.

## Configuración crítica (aprendida a base de tropiezos)

Hay algunos detalles que no son obvios y que cuesta horas si no los conoces. Si vas a partir de este demo, esto es lo que NO está en la documentación oficial:

### 1. Alinear versiones de OTel

Spring Boot 4.0.6 trae `opentelemetry-api 1.55.0`. El bridge Logback en versión `2.27.0-alpha` (única librería alpha que sigue siendo necesaria — ver sección "Por qué la mayoría de deps OTel son redundantes" más abajo) espera `1.61.0`. Sin alinear: `NoSuchMethodError` en `GlobalOpenTelemetry.getOrNoop()`.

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

### 1.1 Por qué la mayoría de deps OTel son redundantes

Es tentador añadir varias librerías OTel "por si acaso" — `opentelemetry-runtime-telemetry-java17`, `opentelemetry-jdbc`, `opentelemetry-spring-kafka`, etc. Casi todas son **redundantes** con Spring Boot 4.

El `spring-boot-starter-opentelemetry` ya trae Micrometer y enchufa el bridge Micrometer → OTel automáticamente. Las métricas JVM (`jvm.memory.used`, `jvm.threads.live`, `process.cpu.usage`, …) las emite Micrometer **sin que añadas nada**. Comprobado mirando `telemetry.sdk.name` en los documentos: dice `io.micrometer`, no `opentelemetry`.

Resultado: en este demo solo hacen falta tres deps OTel:

```xml
<dependency>
  <groupId>org.springframework.boot</groupId>
  <artifactId>spring-boot-starter-opentelemetry</artifactId>
</dependency>
<dependency>
  <groupId>io.opentelemetry</groupId>
  <artifactId>opentelemetry-exporter-otlp</artifactId>
</dependency>
<dependency>
  <groupId>io.opentelemetry.instrumentation</groupId>
  <artifactId>opentelemetry-logback-appender-1.0</artifactId>
</dependency>
```

La única alpha es el `logback-appender` — y se mantiene porque el starter **no instala el appender automáticamente**. Sin esa pieza, los logs salen por consola pero no se exportan vía OTLP (Kibana no recibe ningún log y la correlación trace ↔ log se rompe).

Cuando Spring Boot incluya el appender en el starter, podrás quitar también esta dep y el BOM se podrá borrar entero.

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

### 5. Mapeo completo Micrometer → convenciones OTel APM

La pestaña APM Metrics de Kibana (heap, GC, threads, CPU, classes) está pensada para el Elastic APM agent legacy y consulta nombres y atributos específicos que NO coinciden con la convención que usa Micrometer. Sin un mapeo intermedio, la pestaña aparece vacía o solo renderiza parcialmente.

Se arregla con un processor `transform` en el EDOT Collector (`elk/otel-collector/otel-collector-config.yaml`) que reescribe nombres y atributos solo para las métricas que vienen de Micrometer (`telemetry.sdk.name == "io.micrometer"`):

**Atributos añadidos a la resource:**

| Atributo | Para qué |
|---|---|
| `agent.name = "opentelemetry/java"` | Sin esto, Kibana no detecta el agent Java y muestra "Runtime metrics not available" |
| `service.framework.name = "org.springframework.boot"` | Idem |
| `service.instance.id = service.name` | Sin esto, la columna "JVM instance" aparece como `(null)` |
| `host.name = service.name` | Sin esto, la columna "Host name" aparece como `(null)` |

**Atributos de datapoint añadidos/renombrados:**

| Atributo | Para qué |
|---|---|
| `metricset.name = "app"` | Kibana filtra todas las métricas Java por este atributo |
| `processor.event = "metric"` | Idem |
| `jvm.memory.type` (de `area`, normalizado a `heap` / `non_heap`) | Sin esto, los paneles de Heap y Non-Heap region quedan vacíos. Micrometer usa `nonheap` (sin guion), Kibana espera `non_heap` (con guion) |
| `jvm.memory.pool.name` (de `id`) | Identifica el pool concreto (Eden, Survivor, Metaspace, etc.) |
| `jvm.thread.state` (de `state`) | Kibana lo necesita para el panel de threads por estado |
| `jvm.thread.daemon` (true/false) | Kibana espera la dimensión daemon/non-daemon dentro de `jvm.thread.count` |

**Métricas renombradas:**

| Micrometer | OTel / Kibana |
|---|---|
| `process.cpu.usage` | `jvm.cpu.recent_utilization` |
| `jvm.memory.max` | `jvm.memory.limit` |
| `jvm.memory.usage.after.gc` | `jvm.memory.used_after_last_gc` |
| `jvm.classes.loaded` | `jvm.class.count` |
| `jvm.threads.live` | `jvm.thread.count` (con `jvm.thread.daemon = false`) |
| `jvm.threads.daemon` | `jvm.thread.count` (con `jvm.thread.daemon = true`) |

Con este mapeo, la pestaña APM Metrics renderiza con datos reales en ambos servicios.

> **Aviso sobre el mapping en Elasticsearch.** ES guarda el tipo de cada métrica la primera vez que la ve (gauge / counter). Si renombras `jvm.classes.loaded.count` (counter) a `jvm.class.count` y luego pasas a renombrar desde `jvm.classes.loaded` (gauge), el mapping antiguo persiste y los paneles fallan con `type [counter_double]`. La salida: `DELETE /_data_stream/metrics-generic.otel-default` y dejar que se recree.

### 6. Bindings funcionales en vez de StreamBridge

Tanto `order-api` (Supplier + Sinks) como `order-processor` (Function) usan bindings funcionales puros. Toda la topología vive en `application.yml`, no en strings mágicos del binding repartidos por el código.

Bonus: la traza tiene 5 spans en lugar de 9. Los `streamBridge process` y los spans intermedios del channel de Spring Integration desaparecen.

### 7. Observabilidad sobre Postgres y Kafka (infra)

Además de la observabilidad sobre las apps Java, el EDOT Collector está configurado para extraer métricas dimensionales de la infraestructura:

- **PostgreSQL** (`postgresqlreceiver`): se conecta a `postgres:5432` con el usuario de la app y extrae 19 métricas — conexiones activas, transactions/sec, rollbacks, bgwriter, blocks read, db size, table size, index scans/size, vacuum count. Aparecen en el data stream `metrics-postgresqlreceiver.otel-default` y son visibles en Discover filtrando por `data_stream.dataset: postgresqlreceiver.otel`.

- **Kafka client**: las apps ya emiten ~50 métricas Kafka (`kafka.producer.*`, `kafka.consumer.*`) vía Micrometer, sin configuración extra. Cubren throughput, latencias, rebalance, commits, conexiones.

- **Docker stats** (`docker_stats`): lee CPU, memoria, red y disk de **todos** los contenedores del demo (kafka, postgres, order-api, order-processor, kibana, elasticsearch, otel-collector). El Collector se monta el socket `/var/run/docker.sock` en read-only. Las métricas aparecen en el data stream `metrics-dockerstatsreceiver.otel-default-*` y son visibles en Discover con el filtro `data_stream.dataset:dockerstatsreceiver.otel`.

  ⚠ **Limitación honesta:** la pestaña Kibana **Infrastructure inventory** (`/app/metrics/inventory`) **NO soporta datos OTel-native en 9.4.1**. La razón no es el nombre del índice sino los **nombres de los campos**: el waffle map tiene hardcoded la lista de fields que espera de la integración Metricbeat (`docker.container.id`, `docker.cpu.total.pct`, `docker.memory.usage.pct`, `metricset.module: "docker"`, ...). Nuestros datos OTel-native usan los nombres semconv (`container.id`, `container.cpu.utilization`, `container.memory.percent`), así que la UI no los encuentra aunque cambies el dataset.

  Para que se vieran en esa UI tendríamos que duplicar cada métrica con el nombre Metricbeat, lo que es reimplementar Metricbeat dentro del Collector — fuera del scope del demo. Elastic está incorporando OTel como parte central del stack y el soporte OTel-native para Infrastructure UI está en su roadmap (probablemente 9.4/9.5), pero hoy no está. **Mientras tanto, la vía canónica para visualizar las métricas de infra con datos OTel-native es el dashboard custom (sección 8) y Discover** — funciona perfectamente y es lo que verás cuando arranques el stack.

- **Kafka broker** (no incluido): el EDOT 9.4.1 no incluye `kafkametricsreceiver` y el receiver `jmx` está deprecado. Para métricas de broker (partitions, ISR, request handlers) en producción se monta un JMX exporter como sidecar.

### 8. Dashboard auto-provisionado en Kibana

El servicio `kibana-setup` (el mismo one-shot que crea las data views) importa también un dashboard pre-construido con 6 paneles Lens. Su definición vive en `elk/kibana/dashboards.ndjson` y se monta dentro del contenedor:

```yaml
kibana-setup:
  volumes:
    - ./elk/kibana/setup.sh:/setup.sh:ro
    - ./elk/kibana/dashboards.ndjson:/dashboards.ndjson:ro
```

El script lo importa via Kibana API con `?overwrite=true` (idempotente). Cuando se arranca el stack ELK desde cero, el dashboard aparece automáticamente en **Kibana → Dashboards → OTel Demo — Infra (Postgres + Kafka)** sin necesidad de pasos manuales.

Paneles incluidos:

| Panel | Tipo | Métrica |
|---|---|---|
| Postgres — Active connections | line | `metrics.postgresql.backends` (max) |
| Postgres — Commits vs Rollbacks | stacked bar | `metrics.postgresql.commits` / `metrics.postgresql.rollbacks` (rate) |
| Postgres — Disk blocks read | area | `metrics.postgresql.blocks_read` (rate) |
| Postgres — DB size | big number | `metrics.postgresql.db_size` (max) |
| Kafka — Producer record send rate | line by service | `metrics.kafka.producer.record.send.rate` |
| Kafka — Consumer records lag | line | `metrics.kafka.consumer.fetch.manager.records.lag.max` |

Para añadir paneles o modificar los existentes:

1. Edita el dashboard en Kibana (Visualize / Dashboard).
2. **Stack Management → Saved Objects → Export** → selecciona el dashboard y sus visualizaciones → "Include related objects".
3. Reemplaza el contenido de `elk/kibana/dashboards.ndjson` con el export.

Próxima vez que arranques fresh, los cambios viajan con el repo.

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
│       │   │   └── OrderPublisher.java        ← Supplier<Flux<>> + Sinks.Many
│       │   ├── observability/
│       │   │   └── CorrelationIdFilter.java   ← trace_id OTel → header → UUID
│       │   └── config/
│       │       └── InstallOpenTelemetryAppender.java   ← bridge Logback → OTel + RuntimeMetrics
│       └── resources/
│           ├── application.yml          ← OTLP off
│           ├── application-otel.yml     ← OTLP on (profile "otel")
│           └── logback-spring.xml       ← OTel appender condicional
└── order-processor/
    └── (misma estructura, con Function<Message<In>, Message<Out>> + JPA + extracción manual de trace context)
```

## Lo que cambia entre Post 1 y Post 2

Comparando los dos comandos de arranque, la diferencia es que el Post 2 añade Elasticsearch + Kibana y reemplaza el Collector vanilla por el EDOT Collector. **Las dos apps no cambian en absoluto**: siguen exportando OTLP a `otel-collector:4317`. Lo único que cambia es qué hay detrás de ese hostname.

Esa es la promesa de OpenTelemetry: instrumentas una vez, eliges backend después.
