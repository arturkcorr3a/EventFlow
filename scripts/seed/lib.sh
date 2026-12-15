# Helpers shared by scripts/seed.sh and scripts/compra-teste.sh (sourced, not executed).
#
# Expects the caller to have set -euo pipefail and to run from the repository root.
# Endpoints can be overridden for an environment published on other ports:
#   SEED_KEYCLOAK_URL (default http://localhost:8180)
#   SEED_API_URL      (default http://localhost:8080, the API Gateway)
#   SEED_SENHA        (default Eventflow@2026, the password of every test user)

# Without it, a failing command inside $(...) does not stop the script.
shopt -s inherit_errexit

KC="${SEED_KEYCLOAK_URL:-http://localhost:8180}"
API="${SEED_API_URL:-http://localhost:8080}"
SENHA="${SEED_SENHA:-Eventflow@2026}"
REALM=eventflow

fail() {
  printf 'ERRO: %s\n' "$1" >&2
  exit 1
}

step() { printf '\n== %s\n' "$1"; }
info() { printf '   %s\n' "$1"; }

require_tools() {
  local tool
  for tool in curl jq "$@"; do
    command -v "$tool" >/dev/null 2>&1 || fail "'$tool' não encontrado no PATH."
  done
}

# Value of a variable in .env, which is read but not sourced.
env_value() {
  [[ -f .env ]] || fail "Sem .env: rode 'cp .env.example .env' e suba o ambiente."
  local value
  value="$(sed -n "s/^$1=//p" .env | tail -n 1)"
  [[ -n "$value" ]] || fail "A variável $1 não está no .env."
  printf '%s' "$value"
}

# Calls an endpoint and prints the response body; stops the script unless the HTTP status
# is one of the expected ones. The URL must be the last argument.
# Usage: request <statuses, comma separated> <curl arguments...> <url>
request() {
  local expected="$1"
  shift
  local out status body
  out="$(curl -sS -w '\n%{http_code}' "$@")" || fail "sem resposta de ${*: -1} (o ambiente está de pé?)"
  status="${out##*$'\n'}"
  body="${out%$'\n'*}"
  if [[ ",$expected," != *",$status,"* ]]; then
    printf 'ERRO: %s respondeu %s (esperado %s):\n%s\n' "${*: -1}" "$status" "$expected" "$body" >&2
    exit 1
  fi
  printf '%s' "$body"
}

# Access token of a realm user, through the eventflow-iam client (password grant, tests only).
user_token() {
  request 200 -X POST \
    -d grant_type=password -d client_id=eventflow-iam -d scope=openid \
    --data-urlencode "client_secret=$(env_value KEYCLOAK_IAM_CLIENT_SECRET)" \
    --data-urlencode "username=$1" --data-urlencode "password=$SENHA" \
    "$KC/realms/$REALM/protocol/openid-connect/token" | jq -r .access_token
}

# Calls the API Gateway with a user's token, a JSON body (when given and not empty) and
# extra curl arguments, such as headers.
# Usage: api <statuses> <token> <method> <path> [json [curl arguments...]]
api() {
  local expected="$1" token="$2" method="$3" path="$4"
  local args=(-X "$method" -H "Authorization: Bearer $token")
  if [[ -n "${5:-}" ]]; then
    args+=(-H 'Content-Type: application/json' -d "$5")
  fi
  request "$expected" "${args[@]}" "${@:6}" "$API$path"
}

wait_for_environment() {
  local url
  for url in "$KC/realms/$REALM" "$API/actuator/health"; do
    request 200 "$url" >/dev/null
  done
}
