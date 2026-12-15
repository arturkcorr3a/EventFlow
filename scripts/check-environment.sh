#!/usr/bin/env bash
# Verifies the Docker Compose environment against the ambiente-local spec (US-09).
#
# Usage: scripts/check-environment.sh [--full]
#   (no option)  read-only checks on the running environment (docker compose up -d --wait)
#   --full       also runs the destructive scenarios: stops containers and recreates
#                volumes, so local data (databases, topics, Keycloak users) is lost
#
# Stops at the first failing check with a non-zero exit code.
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$root"

full=false
case "${1:-}" in
  "") ;;
  --full) full=true ;;
  *)
    echo "Usage: $0 [--full]" >&2
    exit 2
    ;;
esac

if [[ ! -f .env ]]; then
  echo "Missing .env: run 'cp .env.example .env' first." >&2
  exit 2
fi

services=(iam inventario checkout emissao telemetria)

pass() { printf '  ok    %s\n' "$1"; }
fail() {
  printf '  FAIL  %s\n' "$1" >&2
  exit 1
}

# Runs a command quietly and reports it as one check.
check() {
  local description="$1"
  shift
  if "$@" >/dev/null 2>&1; then pass "$description"; else fail "$description"; fi
}

# Value of a variable in .env (the file is not sourced, so nothing leaks into the
# environment of the docker compose commands below).
env_value() { sed -n "s/^$1=//p" .env | tail -n 1; }

container_health() {
  docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}none{{end}}' \
    "$(docker compose ps -q "$1")" 2>/dev/null
}

# True when the response body of the URL matches the grep pattern. The body is read in
# full first: piping curl into grep -q fails under pipefail when grep exits before curl
# finishes writing (curl gets SIGPIPE and exits with 23), which happened in the CI runner.
response_contains() {
  local body
  body="$(curl -fsS "$1")" && grep -q "$2" <<<"$body"
}

is_healthy() { [[ "$(container_health "$1")" == healthy ]]; }

# Waits until a container reports the given health status (default timeout: 120 s).
wait_for_health() {
  local name="$1" expected="$2" timeout="${3:-120}"
  local deadline=$((SECONDS + timeout))
  while ((SECONDS < deadline)); do
    [[ "$(container_health "$name")" == "$expected" ]] && return 0
    sleep 2
  done
  return 1
}

# One-shot containers (kafka-init) are checked by their exit code.
completed_successfully() {
  [[ "$(docker inspect -f '{{.State.Status}} {{.State.ExitCode}}' \
    "$(docker compose ps -aq "$1")" 2>/dev/null)" == "exited 0" ]]
}

kafka_tool() {
  local tool="$1"
  shift
  docker compose exec -T kafka "/opt/kafka/bin/$tool" --bootstrap-server kafka:9092 "$@"
}

psql_as() {
  local user="$1" password="$2" database="$3"
  shift 3
  docker compose exec -T -e PGPASSWORD="$password" postgres \
    psql -h 127.0.0.1 -U "$user" -d "$database" -v ON_ERROR_STOP=1 -Atc "$@"
}

# --- PostgreSQL -------------------------------------------------------------

check_postgres() {
  echo "PostgreSQL"
  check "postgres is healthy" is_healthy postgres

  local i service other password output
  for i in "${!services[@]}"; do
    service="${services[$i]}"
    other="${services[$(((i + 1) % ${#services[@]}))]}"
    password="$(env_value "${service^^}_DB_PASSWORD")"
    check "$service connects to ${service}_db" psql_as "$service" "$password" "${service}_db" "select 1"
    output="$(psql_as "$service" "$password" "${other}_db" "select 1" 2>&1 || true)"
    if grep -q "permission denied" <<<"$output"; then
      pass "$service is denied on ${other}_db"
    else
      fail "$service is denied on ${other}_db"
    fi
  done
}

# --- Redis ------------------------------------------------------------------

check_redis() {
  echo "Redis"
  check "redis is healthy" is_healthy redis
  local output
  output="$(docker compose exec -T -e REDISCLI_AUTH= redis redis-cli ping 2>&1 || true)"
  if grep -q NOAUTH <<<"$output"; then
    pass "redis refuses commands without the password"
  else
    fail "redis refuses commands without the password"
  fi
}

# --- Kafka ------------------------------------------------------------------

# Expected topics, from section 7 of docs/estrutura-mensageria-kafka.md:
# topic partitions retention-in-days (each one also has a .DLT with 14 days).
expected_topics=(
  "inventario.eventos 3 7"
  "inventario.reservas 6 7"
  "checkout.pedidos 6 7"
  "emissao.ingressos 3 7"
  "telemetria.navegacao 6 3"
)

check_kafka() {
  echo "Kafka"
  check "kafka is healthy" is_healthy kafka
  check "kafka-init exited with code 0" completed_successfully kafka-init

  local describe day_ms=$((24 * 60 * 60 * 1000))
  describe="$(kafka_tool kafka-topics.sh --describe 2>/dev/null | grep '^Topic:')"

  local entry name partitions days topic retention_ms line
  for entry in "${expected_topics[@]}"; do
    read -r name partitions days <<<"$entry"
    for topic in "$name" "$name.DLT"; do
      if [[ "$topic" == *.DLT ]]; then retention_ms=$((14 * day_ms)); else retention_ms=$((days * day_ms)); fi
      line="$(grep -P "^Topic: \Q$topic\E\t" <<<"$describe" || true)"
      if grep -q "PartitionCount: $partitions	" <<<"$line" && grep -q "retention.ms=$retention_ms\b" <<<"$line"; then
        pass "$topic has $partitions partitions and retention.ms=$retention_ms"
      else
        fail "$topic has $partitions partitions and retention.ms=$retention_ms"
      fi
    done
  done

  local missing=eventflow.check.unknown-topic
  echo "probe" | kafka_tool kafka-console-producer.sh --topic "$missing" \
    --producer-property max.block.ms=5000 >/dev/null 2>&1 || true
  if kafka_tool kafka-topics.sh --list 2>/dev/null | grep -qx "$missing"; then
    fail "publishing to an unknown topic does not create it"
  else
    pass "publishing to an unknown topic does not create it"
  fi
}

# --- Messaging UI and SMTP simulator -------------------------------------------

check_tools() {
  echo "Kafka UI and Mailpit"
  check "kafka-ui is healthy" is_healthy kafka-ui
  if response_contains http://localhost:8090/api/clusters '"status":"ONLINE"' &&
    response_contains 'http://localhost:8090/api/clusters/eventflow/topics?perPage=100' '"name":"checkout.pedidos"'; then
    pass "kafka-ui shows the eventflow cluster online with its topics"
  else
    fail "kafka-ui shows the eventflow cluster online with its topics"
  fi

  check "mailpit is healthy" is_healthy mailpit
  local subject="check-environment $(date +%s)"
  docker compose exec -T mailpit sh -c "printf 'EHLO check\r\nMAIL FROM:<check@eventflow.test>\r\nRCPT TO:<cliente@eventflow.test>\r\nDATA\r\nSubject: $subject\r\n\r\nprobe\r\n.\r\nQUIT\r\n' | nc mailpit 1025" >/dev/null
  if response_contains http://localhost:8025/api/v1/messages "\"Subject\":\"$subject\""; then
    pass "e-mail sent to mailpit:1025 appears on the Mailpit API"
  else
    fail "e-mail sent to mailpit:1025 appears on the Mailpit API"
  fi
}

# --- Keycloak ---------------------------------------------------------------

keycloak=http://localhost:8180

json_field() { sed -n "s/.*\"$1\":\"\([^\"]*\)\".*/\1/p"; }

keycloak_admin_token() {
  curl -fsS -X POST "$keycloak/realms/master/protocol/openid-connect/token" \
    -d grant_type=password -d client_id=admin-cli \
    --data-urlencode "username=$(env_value KEYCLOAK_ADMIN_USER)" \
    --data-urlencode "password=$(env_value KEYCLOAK_ADMIN_PASSWORD)" | json_field access_token
}

keycloak_create_user() {
  curl -fsS -X POST -H "Authorization: Bearer $1" -H 'Content-Type: application/json' \
    "$keycloak/admin/realms/eventflow/users" -d "{\"username\":\"$2\",\"enabled\":true}"
}

keycloak_user_id() {
  curl -fsS -H "Authorization: Bearer $1" \
    "$keycloak/admin/realms/eventflow/users?exact=true&username=$2" | json_field id
}

keycloak_user_exists() { [[ -n "$(keycloak_user_id "$(keycloak_admin_token)" "$1")" ]]; }

topic_has_message() {
  docker compose exec -T kafka /opt/kafka/bin/kafka-console-consumer.sh \
    --bootstrap-server kafka:9092 --topic "$1" --from-beginning --timeout-ms 10000 2>/dev/null |
    grep -qx "$2"
}

check_keycloak() {
  echo "Keycloak"
  check "keycloak is healthy" is_healthy keycloak
  check "realm eventflow publishes its OpenID configuration" \
    curl -fsS "$keycloak/realms/eventflow/.well-known/openid-configuration"

  local token roles role client
  token="$(keycloak_admin_token)"
  [[ -n "$token" ]] || fail "admin token from the master realm"
  roles="$(curl -fsS -H "Authorization: Bearer $token" "$keycloak/admin/realms/eventflow/roles")"
  for role in CLIENTE ORGANIZADOR OPERADOR ADMIN; do
    if grep -q "\"name\":\"$role\"" <<<"$roles"; then pass "realm role $role exists"; else fail "realm role $role exists"; fi
  done
  for client in eventflow-spa eventflow-iam; do
    if curl -fsS -H "Authorization: Bearer $token" \
      "$keycloak/admin/realms/eventflow/clients?clientId=$client" | grep -q "\"clientId\":\"$client\""; then
      pass "client $client exists"
    else
      fail "client $client exists"
    fi
  done

  if curl -fsS -X POST "$keycloak/realms/eventflow/protocol/openid-connect/token" \
    -d grant_type=client_credentials -d client_id=eventflow-iam \
    --data-urlencode "client_secret=$(env_value KEYCLOAK_IAM_CLIENT_SECRET)" | grep -q '"access_token"'; then
    pass "eventflow-iam gets a token with its client credentials"
  else
    fail "eventflow-iam gets a token with its client credentials"
  fi
}

# --- Services, gateway and SPA --------------------------------------------------

one_shot_containers=(kafka-init)
declare -A service_ports=([gateway]=8080 [iam]=8081 [inventario]=8082 [checkout]=8083 [emissao]=8084 [telemetria]=8085 [simulador-pagamento]=8086)

# First migration of a service database: its installed_on only changes if the
# database is recreated.
first_migration() {
  psql_as "$1" "$(env_value "${1^^}_DB_PASSWORD")" "${1}_db" \
    "select min(installed_on) from flyway_schema_history"
}

check_containers() {
  echo "Containers"
  local service health
  for service in $(docker compose config --services); do
    if [[ " ${one_shot_containers[*]} " == *" $service "* ]]; then
      check "$service exited with code 0" completed_successfully "$service"
      continue
    fi
    health="$(container_health "$service")"
    if [[ "$health" == healthy ]]; then
      pass "$service has a healthcheck and is healthy"
    else
      fail "$service has a healthcheck and is healthy (got: ${health:-not running})"
    fi
  done
}

# Startup dependencies, from the table of design decision D8 (C4 architecture) + US-44 observability.
expected_dependencies='checkout: kafka-init=service_completed_successfully keycloak=service_healthy postgres=service_healthy
emissao: kafka-init=service_completed_successfully keycloak=service_healthy mailpit=service_healthy postgres=service_healthy
gateway: checkout=service_healthy emissao=service_healthy iam=service_healthy inventario=service_healthy keycloak=service_healthy telemetria=service_healthy
grafana: prometheus=service_healthy
iam: keycloak=service_healthy postgres=service_healthy redis=service_healthy
inventario: kafka-init=service_completed_successfully keycloak=service_healthy postgres=service_healthy redis=service_healthy
kafka-exporter: kafka-init=service_completed_successfully
kafka-init: kafka=service_healthy
kafka-ui: kafka=service_healthy
keycloak: postgres=service_healthy
prometheus: kafka-exporter=service_healthy
spa: gateway=service_healthy
telemetria: kafka-init=service_completed_successfully keycloak=service_healthy postgres=service_healthy'

declared_dependencies() {
  docker compose config --format json | python3 -c '
import json, sys
services = json.load(sys.stdin)["services"]
for name in sorted(services):
    deps = services[name].get("depends_on", {})
    if deps:
        print(name + ": " + " ".join("{}={}".format(d, deps[d]["condition"]) for d in sorted(deps)))
'
}

check_dependencies() {
  echo "Startup dependencies"
  local declared
  declared="$(declared_dependencies)"
  if [[ "$declared" == "$expected_dependencies" ]]; then
    pass "depends_on matches the C4 architecture (design D8)"
  else
    diff <(echo "$expected_dependencies") <(echo "$declared") >&2 || true
    fail "depends_on matches the C4 architecture (design D8)"
  fi
}

check_services() {
  echo "Services, gateway and SPA"
  local name
  # The payment simulator has no database, so it is not in "services" (US-29).
  for name in gateway "${services[@]}" simulador-pagamento; do
    if response_contains "http://localhost:${service_ports[$name]}/actuator/health" '"status":"UP"'; then
      pass "$name /actuator/health is UP"
    else
      fail "$name /actuator/health is UP"
    fi
  done
  for name in "${services[@]}"; do
    check "$name applied its base migration" first_migration "$name"
  done

  # Headers read in full before grep (see response_contains); a failure shows the answer.
  local preflight
  preflight="$(curl -fsS -o /dev/null -D - -X OPTIONS http://localhost:8080/api/checkout/pedidos \
    -H 'Origin: http://localhost:3000' -H 'Access-Control-Request-Method: POST' \
    -H 'Access-Control-Request-Headers: authorization, idempotency-key, content-type' 2>&1)" || true
  if grep -qi '^access-control-allow-origin: http://localhost:3000' <<<"$preflight"; then
    pass "gateway accepts the CORS preflight from the SPA origin (localhost:3000)"
  else
    printf '%s\n' "$preflight" >&2
    fail "gateway accepts the CORS preflight from the SPA origin (localhost:3000)"
  fi
  if [[ "$(curl -s -o /dev/null -w '%{http_code}' http://localhost:3000/meus-ingressos)" == 200 ]]; then
    pass "SPA serves /meus-ingressos on localhost:3000"
  else
    fail "SPA serves /meus-ingressos on localhost:3000"
  fi
}

# --- Destructive scenarios (--full) -------------------------------------------

check_missing_variable() {
  echo "Missing required variable"
  local env_file project=eventflow-envcheck output
  env_file="$(mktemp)"
  grep -v '^POSTGRES_PASSWORD=' .env >"$env_file"
  if output="$(docker compose -p "$project" --env-file "$env_file" up --no-start 2>&1)"; then
    rm -f "$env_file"
    docker compose -p "$project" down -v >/dev/null 2>&1 || true
    fail "startup without POSTGRES_PASSWORD is refused"
  fi
  rm -f "$env_file"
  if grep -q POSTGRES_PASSWORD <<<"$output" && [[ -z "$(docker compose -p "$project" ps -aq 2>/dev/null)" ]]; then
    pass "startup without POSTGRES_PASSWORD is refused naming the variable"
  else
    fail "startup without POSTGRES_PASSWORD is refused naming the variable"
  fi
}

check_default_role() {
  echo "Keycloak default role"
  local token user_id roles
  token="$(keycloak_admin_token)"
  keycloak_create_user "$token" "$persistence_user"
  user_id="$(keycloak_user_id "$token" "$persistence_user")"
  roles="$(curl -fsS -H "Authorization: Bearer $token" \
    "$keycloak/admin/realms/eventflow/users/$user_id/role-mappings/realm/composite")"
  if grep -q '"name":"CLIENTE"' <<<"$roles"; then
    pass "a new user without explicit roles has CLIENTE"
  else
    fail "a new user without explicit roles has CLIENTE"
  fi
}

check_database_outage() {
  echo "Database outage"
  docker compose stop postgres >/dev/null 2>&1
  local service
  for service in "${services[@]}"; do
    if wait_for_health "$service" unhealthy 180; then
      pass "$service becomes unhealthy with PostgreSQL stopped"
    else
      docker compose start postgres >/dev/null 2>&1
      fail "$service becomes unhealthy with PostgreSQL stopped"
    fi
  done
  docker compose start postgres >/dev/null 2>&1
  for service in "${services[@]}"; do
    check "$service is healthy again after PostgreSQL returns" wait_for_health "$service" healthy 180
  done
}

restart_environment() {
  docker compose down "$@" >/dev/null 2>&1
  docker compose up -d --wait >/dev/null 2>&1 || fail "docker compose up -d --wait after down $*"
}

check_persistence() {
  echo "Persistence across down/up"
  local marker="check-persistence-$(date +%s)" migration
  echo "$marker" | kafka_tool kafka-console-producer.sh --topic telemetria.navegacao >/dev/null 2>&1
  migration="$(first_migration iam)"

  restart_environment
  if [[ "$(first_migration iam)" == "$migration" ]]; then
    pass "migration history survives down/up"
  else
    fail "migration history survives down/up"
  fi
  check "Keycloak user survives down/up" keycloak_user_exists "$persistence_user"
  check "topic messages survive down/up" topic_has_message telemetria.navegacao "$marker"

  echo "Clean environment after down -v/up"
  restart_environment -v
  if keycloak_user_exists "$persistence_user"; then fail "Keycloak user is gone after down -v"; fi
  pass "Keycloak user is gone after down -v"
  if topic_has_message telemetria.navegacao "$marker"; then fail "topic messages are gone after down -v"; fi
  pass "topic messages are gone after down -v"
  if [[ "$(first_migration iam)" == "$migration" ]]; then fail "databases are recreated after down -v"; fi
  pass "databases are recreated after down -v"
  # Databases, users, topics and realm recreated from scratch.
  check_containers
  check_postgres
  check_kafka
  check_keycloak
}

check_dependencies
check_containers
check_postgres
check_redis
check_kafka
check_tools
check_keycloak
check_services

if $full; then
  persistence_user="check-persistence-$(date +%s)"
  check_missing_variable
  check_default_role
  check_database_outage
  check_persistence
fi

echo "Environment OK."
