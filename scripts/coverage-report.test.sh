#!/usr/bin/env bash
# Tests scripts/coverage-report.sh against sample JaCoCo CSV files.
#
# Usage: bash scripts/coverage-report.test.sh
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

header="GROUP,PACKAGE,CLASS,INSTRUCTION_MISSED,INSTRUCTION_COVERED,BRANCH_MISSED,BRANCH_COVERED,LINE_MISSED,LINE_COVERED,COMPLEXITY_MISSED,COMPLEXITY_COVERED,METHOD_MISSED,METHOD_COVERED"

write_csv() {
  local service="$1"
  shift
  mkdir -p "$work/$service"
  printf '%s\n' "$header" "$@" >"$work/$service/jacoco.csv"
}

# Domain 8/10 lines, plus a subpackage; total 8/20.
write_csv iam \
  "iam,br.pucrs.eventflow.iam.domain,Usuario,0,0,0,0,1,5,0,0,0,0" \
  "iam,br.pucrs.eventflow.iam.domain.model,Papel,0,0,0,0,1,3,0,0,0,0" \
  "iam,br.pucrs.eventflow.iam.api,UsuarioController,0,0,0,0,10,0,0,0,0,0"
# Domain exactly at the minimum (7/10).
write_csv inventario \
  "inventario,br.pucrs.eventflow.inventario.domain,Reserva,0,0,0,0,3,7,0,0,0,0"
# Domain below the minimum (5/10); a package that only starts with "domain" is not domain.
write_csv checkout \
  "checkout,br.pucrs.eventflow.checkout.domain,Pedido,0,0,0,0,5,5,0,0,0,0" \
  "checkout,br.pucrs.eventflow.checkout.domainevents,Evento,0,0,0,0,0,10,0,0,0,0"
# No domain package at all.
write_csv gateway \
  "gateway,br.pucrs.eventflow.gateway,GatewayApplication,0,0,0,0,2,1,0,0,0,0"
# Java package different from the component name (9/10 in simulador.domain).
write_csv simulador-pagamento \
  "simulador-pagamento,br.pucrs.eventflow.simulador.domain,Cobranca,0,0,0,0,1,9,0,0,0,0" \
  "simulador-pagamento,br.pucrs.eventflow.simulador.api,CobrancaController,0,0,0,0,0,10,0,0,0,0"
# emissao has no CSV: its unit tests did not finish.

output="$("$root/scripts/coverage-report.sh" "$work" iam inventario checkout gateway \
  simulador-pagamento:simulador emissao)"

failures=0
expect() {
  if ! grep -qxF "$1" <<<"$output"; then
    echo "FAIL: expected line: $1" >&2
    failures=$((failures + 1))
  fi
}

expect '| `iam` | 80,0% | 40,0% | ✅ |'
expect '| `inventario` | 70,0% | 70,0% | ✅ |'
expect '| `checkout` | 50,0% | 75,0% | ❌ abaixo do mínimo |'
expect '| `gateway` | — | 33,3% | — sem código de domínio |'
expect '| `simulador-pagamento` | 90,0% | 95,0% | ✅ |'
expect '| `emissao` | — | — | ❌ sem relatório (os testes não chegaram ao fim) |'
expect 'Gate: mínimo de 70% das linhas do pacote `domain` de cada serviço.'

if [[ "$(grep -c '^| `' <<<"$output")" -ne 6 ]]; then
  echo "FAIL: expected one row per service" >&2
  failures=$((failures + 1))
fi

if ((failures > 0)); then
  echo "--- output ---" >&2
  echo "$output" >&2
  exit 1
fi
echo "coverage-report: all checks passed"
