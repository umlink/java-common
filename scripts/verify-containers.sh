#!/bin/sh
# Exercise the real Compose services without publishing ports or reading local application.yml.
set -eu
cd "$(dirname "$0")/.."
mkdir -p docs/temp
tmp=$(mktemp -d "$PWD/docs/temp/containers-XXXXXXXX")
project=$(basename "$tmp" | tr '[:upper:]' '[:lower:]')
compose() {
    docker compose --project-directory "$tmp" --env-file /dev/null -p "$project" \
        -f "$PWD/deploy/compose.yaml" -f "$tmp/verify.yaml" "$@"
}
cleanup() {
    if [ "$?" -ne 0 ]; then compose logs --tail 40 admin h5 >&2 || true; fi
    compose down --volumes --rmi local
    rm -rf "$tmp"
}
mkdir -p "$tmp/config/admin" "$tmp/config/h5"
cat >"$tmp/verify.yaml" <<YAML
services:
  admin:
    build: { context: "$PWD/backend" }
    volumes: !override ["$tmp/config/admin:/app/config:ro"]
    ports: !reset []
  h5:
    build: { context: "$PWD/backend" }
    volumes: !override ["$tmp/config/h5:/app/config:ro"]
    ports: !reset []
  mysql:
    image: mysql:8.4
    environment:
      MYSQL_RANDOM_ROOT_PASSWORD: "yes"
      MYSQL_DATABASE: containers_test
      MYSQL_USER: fixture
      MYSQL_PASSWORD: fixture
    healthcheck:
      test: ["CMD", "mysql", "-h127.0.0.1", "-ufixture", "-pfixture", "containers_test", "-e", "SELECT 1"]
      interval: 2s
      timeout: 5s
      retries: 60
YAML
trap cleanup EXIT
trap 'exit 1' INT TERM

probe() {
    result=$(docker exec "$container" curl -sS --max-time 8 --retry "${3:-0}" --retry-delay 1 \
        -o /dev/null -w '%{http_code}' "http://127.0.0.1:8080/actuator/health/$1")
    echo "$1 returned $result (expected $2)"
    [ "$result" = "$2" ]
}
boot() {
    compose up -d --wait --wait-timeout 120 "$1"
    container=$(compose ps -q "$1")
    [ "$(docker inspect -f '{{.State.Health.Status}}' "$container")" = healthy ]
    [ "$(docker exec "$container" id -u)" = 10001 ]
    probe liveness 200
    probe readiness 200
}
stop() {
    compose stop -t 20 "$1"
    code=$(docker inspect -f '{{.State.ExitCode}}' "$container")
    echo "$1 stopped with exit code $code"
    # JVM shutdown hook after SIGTERM may return 143.
    [ "$code" = 0 ] || [ "$code" = 143 ]
    started=$(docker inspect -f '{{.State.StartedAt}}' "$container")
    docker logs --since "$started" "$container" 2>&1 | grep -q 'Graceful shutdown complete'
}

compose build admin h5
for app in admin h5; do
    boot "$app"
    stop "$app"
done

business=admin-business
security=admin
if [ -f backend/modules/platform-agent/pom.xml ]; then
    business=agent
    security=agent
fi
cat >"$tmp/config/admin/application.yml" <<YAML
spring:
  profiles:
    active: [$business, docs]
  datasource:
    url: jdbc:mysql://mysql:3306/containers_test
    username: fixture
    password: fixture
    hikari:
      connection-timeout: 2000
      validation-timeout: 1000
$security:
  security:
    issuer: https://issuer.example.test
    audience: agent-api
    jwk-set-uri: https://issuer.example.test/keys
platform:
  api:
    prefix: /check
YAML
echo 'spring.profiles.active: docs' >"$tmp/config/h5/application.yml"
chmod 644 "$tmp"/config/*/application.yml
boot h5
h5_docs=$(docker exec "$container" curl -fsS http://127.0.0.1:8080/v3/api-docs)
printf '%s' "$h5_docs" | grep -q '"openapi"'
if printf '%s' "$h5_docs" | grep -q '/admin/'; then
    echo "Admin routes leaked into H5 OpenAPI" >&2
    exit 1
fi
stop h5
compose up -d --wait --wait-timeout 150 mysql
boot admin
admin_docs=$(docker exec "$container" curl -fsS http://127.0.0.1:8080/v3/api-docs)
printf '%s\n' "$admin_docs" | grep -q '"openapi"'
if [ "$business" = agent ]; then
    printf '%s\n' "$admin_docs" | grep -q '"/check/agent/admin/agents"'
    compose exec -T -e MYSQL_PWD=fixture mysql mysql -ufixture -BN containers_test \
        -e 'SELECT id FROM agent LIMIT 1; SELECT version FROM flyway_schema_history WHERE success' | grep -qx 1
else
    if printf '%s\n' "$admin_docs" | grep -q '"/check/agent/'; then exit 1; fi
    tables=$(compose exec -T -e MYSQL_PWD=fixture mysql mysql -ufixture -BN containers_test \
        -e "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='agent'")
    [ "$tables" = 0 ]
fi
demo_tables=$(compose exec -T -e MYSQL_PWD=fixture mysql mysql -ufixture -BN containers_test \
    -e "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name IN ('demo_product','demo_order','demo_inventory')")
[ "$demo_tables" = 0 ]

compose stop mysql
probe readiness 503
probe liveness 200
compose up -d --wait --wait-timeout 150 mysql
# Allow the pool to reconnect after MySQL comes back.
probe readiness 200 10
stop admin
