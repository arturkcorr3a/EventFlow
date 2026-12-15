#!/usr/bin/env bash
# Creates the EventFlow topics and their dead letter topics (.DLT), run by the
# kafka-init container on every startup.
#
# The table mirrors section 7 of docs/estrutura-mensageria-kafka.md (US-06): change
# both in the same PR. --if-not-exists keeps existing topics untouched, so a change
# of partitions or retention needs `docker compose down -v` in development.
set -euo pipefail

bootstrap="${BOOTSTRAP_SERVER:-kafka:9092}"
kafka_topics=/opt/kafka/bin/kafka-topics.sh

day_ms=$((24 * 60 * 60 * 1000))
dlt_retention_ms=$((14 * day_ms))

# topic partitions retention-in-days
topics=(
  "inventario.eventos 3 7"
  "inventario.reservas 6 7"
  "checkout.pedidos 6 7"
  "emissao.ingressos 3 7"
  "telemetria.navegacao 6 3"
)

create_topic() {
  local name="$1" partitions="$2" retention_ms="$3"
  "$kafka_topics" --bootstrap-server "$bootstrap" --create --if-not-exists \
    --topic "$name" --partitions "$partitions" --replication-factor 1 \
    --config retention.ms="$retention_ms"
}

for entry in "${topics[@]}"; do
  read -r name partitions retention_days <<<"$entry"
  create_topic "$name" "$partitions" $((retention_days * day_ms))
  # Same partition count as the source topic: the dead letter publisher keeps the
  # original partition number.
  create_topic "$name.DLT" "$partitions" "$dlt_retention_ms"
done

echo "Topics ready:"
"$kafka_topics" --bootstrap-server "$bootstrap" --list
