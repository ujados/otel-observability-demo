#!/bin/bash
# Crea las data views básicas en Kibana para que puedas explorar los datos
# desde el primer momento sin tener que pasar por "Stack Management → Data
# Views". Idempotente: si las data views ya existen, no falla.

set -eu

KIBANA_URL="${KIBANA_URL:-http://kibana:5601}"
ADMIN_PASSWORD="${ADMIN_PASSWORD:?ADMIN_PASSWORD env var is required}"

echo "[kibana-setup] Esperando a que Kibana esté listo..."
until curl -sf -u "admin:${ADMIN_PASSWORD}" "${KIBANA_URL}/api/status" > /dev/null; do
  sleep 3
done
echo "[kibana-setup] Kibana responde."

create_data_view() {
  local id="$1"
  local title="$2"
  local name="$3"

  curl -sf -u "admin:${ADMIN_PASSWORD}" \
    -X POST "${KIBANA_URL}/api/data_views/data_view" \
    -H 'kbn-xsrf: true' \
    -H 'Content-Type: application/json' \
    -d "{
      \"data_view\": {
        \"id\": \"${id}\",
        \"title\": \"${title}\",
        \"name\": \"${name}\",
        \"timeFieldName\": \"@timestamp\"
      },
      \"override\": true
    }" > /dev/null && echo "[kibana-setup] Data view '${name}' creada."
}

create_data_view "traces-otel" "traces-*" "OTel traces"
create_data_view "logs-otel" "logs-*" "OTel logs"
create_data_view "metrics-otel" "metrics-*" "OTel metrics"

echo "[kibana-setup] OK. Abre http://localhost:5601 y explora en Discover."
