#!/usr/bin/env bash
# Creates one database and one owner per service, plus Keycloak's, on the first start.
#
# The postgres image runs the scripts in /docker-entrypoint-initdb.d only when the
# data volume is empty: after changing this file, recreate it with `docker compose down -v`.
#
# Each database is reachable only by its owner (and the superuser): CONNECT is revoked
# from PUBLIC, so a service cannot open another service's database.
set -euo pipefail

create_database() {
  local owner="$1" password="$2"
  psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres \
    -v owner="$owner" -v database="${owner}_db" -v password="$password" <<'SQL'
CREATE ROLE :"owner" LOGIN PASSWORD :'password';
CREATE DATABASE :"database" OWNER :"owner";
REVOKE CONNECT ON DATABASE :"database" FROM PUBLIC;
SQL
  echo "Created database ${owner}_db owned by $owner."
}

create_database iam "$IAM_DB_PASSWORD"
create_database inventario "$INVENTARIO_DB_PASSWORD"
create_database checkout "$CHECKOUT_DB_PASSWORD"
create_database emissao "$EMISSAO_DB_PASSWORD"
create_database telemetria "$TELEMETRIA_DB_PASSWORD"
create_database keycloak "$KEYCLOAK_DB_PASSWORD"
