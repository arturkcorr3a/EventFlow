#!/usr/bin/env bash
# Builds the Markdown coverage report published by the CI pipeline.
#
# Usage: scripts/coverage-report.sh <reports-dir> <service[:package]>...
#   reports-dir  directory holding <service>/jacoco.csv for each service
#   service      services expected in the report, in display order; append
#                ":<package>" when the Java package differs from the name
#                (simulador-pagamento:simulador)
#
# For each service, prints the line coverage of the domain package
# (br.pucrs.eventflow.<package>.domain and subpackages), the total line coverage
# and whether the domain gate passes. The minimum matches coverage.domain.minimum
# in the service POMs; override it with COVERAGE_DOMAIN_MINIMUM (a ratio, e.g. 0.70).
set -euo pipefail

if [[ $# -lt 2 ]]; then
  echo "Usage: $0 <reports-dir> <service>..." >&2
  exit 2
fi

reports_dir="$1"
shift
minimum="${COVERAGE_DOMAIN_MINIMUM:-0.70}"

echo "## Cobertura dos testes unitários"
echo
echo "Gate: mínimo de $(awk -v m="$minimum" 'BEGIN { printf "%d", m * 100 }')% das linhas do pacote \`domain\` de cada serviço."
echo
echo "| Serviço | Domínio | Total | Gate |"
echo "|---|---|---|---|"

for entry in "$@"; do
  service="${entry%%:*}"
  package="${entry#*:}"
  csv="$reports_dir/$service/jacoco.csv"
  if [[ ! -f "$csv" ]]; then
    echo "| \`$service\` | — | — | ❌ sem relatório (os testes não chegaram ao fim) |"
    continue
  fi
  # CSV columns: GROUP,PACKAGE,CLASS,...,LINE_MISSED (8),LINE_COVERED (9),...
  awk -F, -v service="$service" -v package="$package" -v minimum="$minimum" '
    function percent(covered, total) {
      value = sprintf("%.1f%%", covered * 100 / total)
      sub(/\./, ",", value)
      return value
    }
    NR == 1 { next }
    {
      total_missed += $8
      total_covered += $9
      if ($2 == domain || index($2, domain ".") == 1) {
        domain_missed += $8
        domain_covered += $9
      }
    }
    BEGIN { domain = "br.pucrs.eventflow." package ".domain" }
    END {
      total_lines = total_missed + total_covered
      domain_lines = domain_missed + domain_covered
      total_text = total_lines > 0 ? percent(total_covered, total_lines) : "—"
      if (domain_lines == 0) {
        domain_text = "—"
        gate = "— sem código de domínio"
      } else {
        domain_text = percent(domain_covered, domain_lines)
        gate = domain_covered / domain_lines >= minimum ? "✅" : "❌ abaixo do mínimo"
      }
      printf "| `%s` | %s | %s | %s |\n", service, domain_text, total_text, gate
    }
  ' "$csv"
done
