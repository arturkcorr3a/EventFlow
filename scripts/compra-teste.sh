#!/usr/bin/env bash
# Runs one purchase through the APIs, as the SPA will once it has the checkout screens:
# reservation in the Inventário, order and payment in the Checkout. Uses the data of
# scripts/seed.sh. Only standing sectors (PISTA): the API has no public list of seat ids yet.
#
# Usage: scripts/compra-teste.sh [options]
#   --ate reserva|pedido|pagamento  where to stop (default: pagamento)
#   --evento <nome>                 published event (default: Festival Aurora)
#   --setor <nome>                  PISTA sector (default: the event's first available one)
#   --quantidade <n>                places, 1 to 10 (default: 2)
#   --cartao <numero>               test card of the payment simulator (default: approved,
#                                   4111111111111111; refused: 4000000000000002)
#   --cliente <email>               buyer (default: cliente@example.com)
#
# Prints the ids and the links to follow the purchase in the SPA, the Kafka UI and the APIs.
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$root"
# shellcheck source=seed/lib.sh
source scripts/seed/lib.sh

usage() {
  sed -n '6,13p' "$0" | sed 's/^# \{0,1\}//' >&2
  exit 2
}

ate=pagamento
evento='Festival Aurora'
setor=''
quantidade=2
cartao=4111111111111111
cliente=cliente@example.com
while [[ $# -gt 0 ]]; do
  [[ $# -ge 2 ]] || usage
  case "$1" in
    --ate) ate="$2" ;;
    --evento) evento="$2" ;;
    --setor) setor="$2" ;;
    --quantidade) quantidade="$2" ;;
    --cartao) cartao="$2" ;;
    --cliente) cliente="$2" ;;
    *) usage ;;
  esac
  shift 2
done
[[ "$ate" =~ ^(reserva|pedido|pagamento)$ ]] || usage

require_tools uuidgen
wait_for_environment
token="$(user_token "$cliente")"

step "Evento"
evento_id="$(request 200 -G --data-urlencode "q=$evento" --data-urlencode size=100 \
  "$API/api/inventario/catalogo/eventos" |
  jq -r --arg n "$evento" '[.itens[] | select(.nome == $n)][0].id // empty')"
[[ -n "$evento_id" ]] || fail "evento publicado '$evento' não encontrado no catálogo (rodou scripts/seed.sh?)"
detalhe="$(request 200 "$API/api/inventario/catalogo/eventos/$evento_id")"
setor_json="$(jq -c --arg s "$setor" '[.setores[]
  | select(.tipo == "PISTA" and .disponivel and ($s == "" or .nome == $s))][0] // empty' <<<"$detalhe")"
[[ -n "$setor_json" ]] || fail "nenhum setor de pista disponível${setor:+ com o nome '$setor'} em '$evento'"
info "$evento, setor $(jq -r .nome <<<"$setor_json"), lote $(jq -r '.loteVigente.nome' <<<"$setor_json") a R$ $(jq -r '.loteVigente.preco' <<<"$setor_json")"

step "Reserva ($cliente)"
reserva="$(api 201 "$token" POST /api/inventario/reservas "$(jq -n \
  --arg e "$evento_id" --arg s "$(jq -r .id <<<"$setor_json")" --argjson q "$quantidade" \
  '{eventoId: $e, assentoIds: [], pista: [{setorId: $s, quantidade: $q}]}')")"
reserva_id="$(jq -r .id <<<"$reserva")"
info "reserva $reserva_id: $(jq -r .estado <<<"$reserva"), expira em $(jq -r .expiraEm <<<"$reserva")"
info "SPA: http://localhost:3000/reservas/$reserva_id"

[[ "$ate" == reserva ]] && exit 0

step "Pedido"
pedido="$(api 201 "$token" POST /api/checkout/pedidos "$(jq -n --arg r "$reserva_id" '{reservaId: $r}')" \
  -H "Idempotency-Key: $(uuidgen)")"
pedido_id="$(jq -r .id <<<"$pedido")"
info "pedido $pedido_id: $(jq -r .estado <<<"$pedido"), total R$ $(jq -r .valorTotal <<<"$pedido")"
info "consulta: GET $API/api/checkout/pedidos/$pedido_id (token de $cliente)"

[[ "$ate" == pedido ]] && exit 0

step "Pagamento (cartão $cartao)"
# 502 and 503 are the gateway failures the Checkout reports (see services/checkout/README.md).
inicio="$(api 202,502,503 "$token" POST "/api/checkout/pedidos/$pedido_id/pagamentos" \
  "$(jq -n --arg c "$cartao" '{numeroCartao: $c}')" -H "Idempotency-Key: $(uuidgen)")"
if [[ "$(jq -r '.pagamento.id // empty' <<<"$inicio")" == "" ]]; then
  info "o pagamento não começou: $(jq -c . <<<"$inicio")"
  exit 1
fi
info "pagamento $(jq -r .pagamento.id <<<"$inicio"): $(jq -r .pagamento.estado <<<"$inicio"), pedido $(jq -r .pedidoEstado <<<"$inicio")"

# The result arrives by webhook: wait for the order to leave AGUARDANDO.
estado=AGUARDANDO
for _ in $(seq 1 30); do
  pedido="$(api 200 "$token" GET "/api/checkout/pedidos/$pedido_id")"
  estado="$(jq -r .estado <<<"$pedido")"
  [[ "$estado" != AGUARDANDO ]] && break
  sleep 1
done
info "pedido $estado; pagamentos: $(jq -c '[.pagamentos[] | {estado, motivoRecusa}]' <<<"$pedido")"

if [[ "$estado" == PAGO ]]; then
  # order.paid goes through the outbox and Kafka to the Inventário.
  reserva_estado=ATIVA
  for _ in $(seq 1 30); do
    reserva_estado="$(api 200 "$token" GET "/api/inventario/reservas/$reserva_id" | jq -r .estado)"
    [[ "$reserva_estado" != ATIVA ]] && break
    sleep 1
  done
  info "reserva no Inventário: $reserva_estado"
fi

step "Acompanhar"
info "Kafka UI: http://localhost:8090 (tópicos inventario.reservas e checkout.pedidos)"
info "Grafana: http://localhost:3001"
