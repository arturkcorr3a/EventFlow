#!/usr/bin/env bash
# Turns the filters triggered in dorny/paths-filter into the CI job matrices.
#
# Usage: scripts/ci-components.sh '<changes>'
#   changes  JSON array with the names of the triggered filters, e.g. '["iam","frontend"]'
#
# Prints three lines for $GITHUB_OUTPUT, each a JSON array of components:
#   components   every changed component (lint, build, unit tests, images, publish)
#   maven        changed Maven projects (coverage report)
#   integration  changed domain services, the only ones with Failsafe *IT tests
# The "pipeline" filter selects every component.
#
# Catalog fields: "domain" marks the domain services (integration tests and the domain
# coverage gate); "coverageGate" applies the gate to a non-domain component; "package"
# is the Java package when it differs from the name (br.pucrs.eventflow.<package>).
set -euo pipefail

if [[ $# -ne 1 ]]; then
  echo "Usage: $0 '<changes-json>'" >&2
  exit 2
fi

catalog='[
  {"name": "iam", "path": "services/iam", "kind": "maven", "domain": true},
  {"name": "inventario", "path": "services/inventario", "kind": "maven", "domain": true},
  {"name": "checkout", "path": "services/checkout", "kind": "maven", "domain": true},
  {"name": "emissao", "path": "services/emissao", "kind": "maven", "domain": true},
  {"name": "telemetria", "path": "services/telemetria", "kind": "maven", "domain": true},
  {"name": "gateway", "path": "services/gateway", "kind": "maven", "domain": false},
  {"name": "simulador-pagamento", "path": "services/simulador-pagamento", "kind": "maven", "domain": false, "coverageGate": true, "package": "simulador"},
  {"name": "frontend", "path": "frontend", "kind": "node", "domain": false}
]'

selected="$(jq -c --argjson changes "$1" '
  if ($changes | index("pipeline")) then .
  else map(select(.name as $name | $changes | index($name)))
  end
' <<<"$catalog")"

echo "components=$selected"
echo "maven=$(jq -c 'map(select(.kind == "maven"))' <<<"$selected")"
echo "integration=$(jq -c 'map(select(.domain))' <<<"$selected")"
