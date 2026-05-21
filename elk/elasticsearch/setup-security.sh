#!/bin/bash
# Crea el usuario admin del demo. Es idempotente: si ya existe, devuelve OK.
#
# Se ejecuta una sola vez al arrancar el stack (servicio "es-setup").
# Kibana y el EDOT Collector se autentican como `admin` directamente para
# mantener el demo simple — en producción cada uno tendría su usuario
# dedicado con privilegios mínimos.

set -eu

ES_URL="${ES_URL:-http://elasticsearch:9200}"
ELASTIC_PASSWORD="${ELASTIC_PASSWORD:?ELASTIC_PASSWORD env var is required}"
ADMIN_PASSWORD="${ADMIN_PASSWORD:-password}"

echo "[setup-security] Esperando a que Elasticsearch esté listo..."
until curl -sf -u "elastic:${ELASTIC_PASSWORD}" "${ES_URL}/_cluster/health" > /dev/null; do
  sleep 2
done
echo "[setup-security] Elasticsearch responde."

# Crea (o actualiza) el usuario admin con role superuser. Lo usa Kibana
# para autenticarse contra ES, el Collector para escribir telemetría y
# tú para entrar a Kibana en el navegador.
echo "[setup-security] Configurando usuario admin..."
curl -sf -u "elastic:${ELASTIC_PASSWORD}" \
  -X POST "${ES_URL}/_security/user/admin" \
  -H 'Content-Type: application/json' \
  -d "{\"password\":\"${ADMIN_PASSWORD}\",\"roles\":[\"superuser\"],\"full_name\":\"Admin (demo)\"}" > /dev/null

# Kibana sigue necesitando que el built-in `kibana_system` tenga una
# contraseña conocida (no se puede borrar, es del sistema). La fijamos a
# la misma de admin para que kibana.yml use una sola variable.
echo "[setup-security] Sincronizando contraseña de kibana_system..."
curl -sf -u "elastic:${ELASTIC_PASSWORD}" \
  -X POST "${ES_URL}/_security/user/kibana_system/_password" \
  -H 'Content-Type: application/json' \
  -d "{\"password\":\"${ADMIN_PASSWORD}\"}" > /dev/null

echo "[setup-security] OK"
