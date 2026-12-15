#!/usr/bin/env bash
# Populates the running Docker Compose environment with test data (US-09): users of every
# role in Keycloak and the IAM, an approved Organizador with a pending one, and events of
# the Inventário in several situations (scripts/seed/eventos.json).
#
# Usage: scripts/seed.sh
#
# Everything goes through the public APIs (Keycloak Admin API, IAM and Inventário through
# the API Gateway), so the data passes the same rules, outbox and events as a real user's.
# Running it again is safe: users, requests and events that already exist are kept, and
# the passwords are reset to SEED_SENHA. Dates are relative to the moment of the run.
# Requires the environment up (docker compose up -d --wait), curl and jq.
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$root"
# shellcheck source=seed/lib.sh
source scripts/seed/lib.sh

if [[ $# -gt 0 ]]; then
  echo "Usage: $0" >&2
  exit 2
fi

require_tools

ADMIN=admin@example.com
OPERADOR=operador@example.com
ORGANIZADOR=organizador@example.com
ORGANIZADOR_PENDENTE=organizador.pendente@example.com
CLIENTE=cliente@example.com
CLIENTE2=cliente2@example.com

# --- Keycloak Admin API ------------------------------------------------------------------

kc_admin_token() {
  request 200 -X POST -d grant_type=password -d client_id=admin-cli \
    --data-urlencode "username=$(env_value KEYCLOAK_ADMIN_USER)" \
    --data-urlencode "password=$(env_value KEYCLOAK_ADMIN_PASSWORD)" \
    "$KC/realms/master/protocol/openid-connect/token" | jq -r .access_token
}

kc() {
  local expected="$1" method="$2" path="$3"
  local args=(-X "$method" -H "Authorization: Bearer $KC_TOKEN")
  if [[ $# -ge 4 ]]; then
    args+=(-H 'Content-Type: application/json' -d "$4")
  fi
  request "$expected" "${args[@]}" "$KC/admin/realms/$REALM$path"
}

kc_user_id() {
  request 200 -G -H "Authorization: Bearer $KC_TOKEN" \
    --data-urlencode "email=$1" --data-urlencode exact=true \
    "$KC/admin/realms/$REALM/users" | jq -r '.[0].id // empty'
}

# Creates the user (e-mail as login, verified, no pending action) or resets its password.
# Prints the Keycloak id, which is the sub of the user's tokens.
ensure_user() {
  local email="$1" first="$2" last="$3" id
  id="$(kc_user_id "$email")"
  if [[ -z "$id" ]]; then
    kc 201 POST /users "$(jq -n --arg e "$email" --arg f "$first" --arg l "$last" --arg p "$SENHA" '{
      username: $e, email: $e, firstName: $f, lastName: $l, enabled: true, emailVerified: true,
      requiredActions: [], credentials: [{type: "password", value: $p, temporary: false}]}')" >/dev/null
    id="$(kc_user_id "$email")"
    info "criado: $email" >&2
  else
    kc 204 PUT "/users/$id/reset-password" \
      "$(jq -n --arg p "$SENHA" '{type: "password", value: $p, temporary: false}')" >/dev/null
    info "já existia: $email (senha redefinida)" >&2
  fi
  printf '%s' "$id"
}

grant_realm_role() {
  local id="$1" role="$2" rep
  rep="$(kc 200 GET "/roles/$role")"
  kc 204 POST "/users/$id/role-mappings/realm" "[$rep]" >/dev/null
}

# --- IAM ---------------------------------------------------------------------------------

# Opens the user's IAM profile (created on the first GET /api/iam/me).
open_profile() { api 200 "$1" GET /api/iam/me >/dev/null; }

# Ensures the user's organizer request exists; prints its id and state.
ensure_request() {
  local token="$1" razao="$2" cnpj="$3" contato="$4" body
  body="$(api 200,404 "$token" GET /api/iam/organizadores/me)"
  if [[ "$(jq -r '.id // empty' <<<"$body")" == "" ]]; then
    body="$(api 201 "$token" POST /api/iam/organizadores \
      "$(jq -n --arg r "$razao" --arg c "$cnpj" --arg t "$contato" \
        '{razaoSocial: $r, cnpj: $c, contato: $t}')")"
  fi
  jq -r '"\(.id) \(.estado)"' <<<"$body"
}

# --- Inventário --------------------------------------------------------------------------

# Creates one event of eventos.json (index $1) with image, map and lots, and publishes it
# when the file asks to. Skips an event whose name the Organizador already has.
ensure_event() {
  local token="$1" index="$2" spec nome id body mapa lote setor_id
  spec="$(jq --argjson now "$NOW" --argjson i "$index" '
    def hora(d): ((($now + d * 86400) / 3600) | floor) * 3600;
    .[$i] | . as $e
    | (((($now / 86400) | floor) + $e.diasAteEvento) * 86400 + 23 * 3600) as $data
    | . + {
        dataHora: ($data | todate),
        aberturaVendasEm: (hora($e.diasAteAberturaVendas) | todate),
        lotes: [.lotes[] | . + {
          inicioVenda: (hora(.diasInicio) | todate),
          fimVenda: ((if .diasFim == null then $data else hora(.diasFim) end) | todate)
        }]
      }' scripts/seed/eventos.json)"
  nome="$(jq -r .nome <<<"$spec")"

  if jq -e --arg n "$nome" 'any(.itens[]; .nome == $n)' <<<"$EVENTOS_EXISTENTES" >/dev/null; then
    info "já existia: $nome"
    return
  fi

  body="$(api 201 "$token" POST /api/inventario/organizador/eventos \
    "$(jq '{nome, descricao, categoria, dataHora, local, cidade, aberturaVendasEm}' <<<"$spec")")"
  id="$(jq -r .id <<<"$body")"

  if [[ "$(jq -r '.imagem // empty' <<<"$spec")" != "" ]]; then
    request 200 -X PUT -H "Authorization: Bearer $token" \
      -F "arquivo=@scripts/seed/$(jq -r .imagem <<<"$spec");type=image/jpeg" \
      "$API/api/inventario/organizador/eventos/$id/imagem" >/dev/null
  fi

  if [[ "$(jq '.setores | length' <<<"$spec")" -gt 0 ]]; then
    mapa="$(api 200 "$token" PUT "/api/inventario/organizador/eventos/$id/mapa" \
      "$(jq '{setores}' <<<"$spec")")"
    while IFS= read -r lote; do
      setor_id="$(jq -r --arg s "$(jq -r .setor <<<"$lote")" \
        '.setores[] | select(.nome == $s) | .id' <<<"$mapa")"
      api 201 "$token" POST "/api/inventario/organizador/eventos/$id/lotes" \
        "$(jq --arg s "$setor_id" '{setorId: $s, nome, preco, quantidade, inicioVenda, fimVenda}' \
          <<<"$lote")" >/dev/null
    done < <(jq -c '.lotes[]' <<<"$spec")
  fi

  if [[ "$(jq -r .publicar <<<"$spec")" == true ]]; then
    api 200 "$token" POST "/api/inventario/organizador/eventos/$id/publicar" >/dev/null
    info "publicado: $nome ($(jq -r .dataHora <<<"$spec"))"
  else
    info "rascunho: $nome"
  fi
}

# --- Run ---------------------------------------------------------------------------------

step "Ambiente"
wait_for_environment
info "Keycloak em $KC e API Gateway em $API respondendo"
KC_TOKEN="$(kc_admin_token)"
NOW="$(date +%s)"

step "Usuários no Keycloak (senha de todos: $SENHA)"
admin_id="$(ensure_user "$ADMIN" Alice Martins)"
operador_id="$(ensure_user "$OPERADOR" Otávio Rocha)"
ensure_user "$ORGANIZADOR" Olívia Prado >/dev/null
ensure_user "$ORGANIZADOR_PENDENTE" Pedro Nunes >/dev/null
ensure_user "$CLIENTE" Carla Souza >/dev/null
ensure_user "$CLIENTE2" Caio Lima >/dev/null
# The first Admin has no one to grant the role through the IAM: Keycloak directly.
grant_realm_role "$admin_id" ADMIN

step "Perfis e papéis no IAM"
admin_token="$(user_token "$ADMIN")"
for email in "$ADMIN" "$OPERADOR" "$ORGANIZADOR" "$ORGANIZADOR_PENDENTE" "$CLIENTE" "$CLIENTE2"; do
  open_profile "$(user_token "$email")"
done
info "perfis abertos (GET /api/iam/me)"
api 204 "$admin_token" PUT "/api/iam/admin/usuarios/$operador_id/papeis/OPERADOR" >/dev/null
info "OPERADOR atribuído a $OPERADOR"

# Command substitution, not < <(...): a failed request has to stop the script.
pedido="$(ensure_request "$(user_token "$ORGANIZADOR")" \
  'Produtora Aurora Ltda' 11222333000181 "$ORGANIZADOR")"
read -r solicitacao estado <<<"$pedido"
if [[ "$estado" == PENDENTE ]]; then
  api 200 "$admin_token" POST "/api/iam/admin/organizadores/$solicitacao/aprovar" >/dev/null
  estado=APROVADO
fi
info "credenciamento de $ORGANIZADOR: $estado"
pedido="$(ensure_request "$(user_token "$ORGANIZADOR_PENDENTE")" \
  'Pedro Nunes Eventos ME' 44555666000181 "$ORGANIZADOR_PENDENTE")"
read -r _ estado <<<"$pedido"
info "credenciamento de $ORGANIZADOR_PENDENTE: $estado (para aprovar em /admin/organizadores)"

step "Eventos do Organizador ($ORGANIZADOR)"
# New token: the ORGANIZADOR role was granted after the previous one was issued.
organizador_token="$(user_token "$ORGANIZADOR")"
EVENTOS_EXISTENTES="$(api 200 "$organizador_token" GET '/api/inventario/organizador/eventos?size=100')"
for index in $(seq 0 $(($(jq length scripts/seed/eventos.json) - 1))); do
  ensure_event "$organizador_token" "$index"
done

step "Pronto"
cat <<EOF
   SPA: http://localhost:3000 (Entrar com um dos e-mails abaixo e a senha $SENHA)

   E-mail                              Papéis
   $ADMIN                   ADMIN, CLIENTE
   $OPERADOR                OPERADOR, CLIENTE
   $ORGANIZADOR             ORGANIZADOR, CLIENTE (Produtora Aurora Ltda, aprovada)
   $ORGANIZADOR_PENDENTE    CLIENTE (credenciamento pendente)
   $CLIENTE                 CLIENTE
   $CLIENTE2                CLIENTE

   Uma compra de ponta a ponta: scripts/compra-teste.sh
EOF
