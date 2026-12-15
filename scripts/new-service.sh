#!/usr/bin/env bash
# Generates a microservice from the template in services/_template/.
#
# Usage: scripts/new-service.sh <name> <port> [target-dir]
#   name        lowercase letters and digits (becomes the Java package and artifactId)
#   port        default HTTP port of the service
#   target-dir  where to create the service (default: services/)
#
# Replaces the __service__, __Service__ and __port__ placeholders in file contents
# and in file and directory names, then formats the generated code (spotless:apply).
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
template="$root/services/_template"

if [[ $# -lt 2 || $# -gt 3 ]]; then
  echo "Usage: $0 <name> <port> [target-dir]" >&2
  exit 2
fi

name="$1"
port="$2"
target_base="${3:-$root/services}"

if [[ ! "$name" =~ ^[a-z][a-z0-9]*$ ]]; then
  echo "Invalid name: '$name'. Use lowercase letters and digits, starting with a letter." >&2
  exit 2
fi
if [[ ! "$port" =~ ^[0-9]+$ ]] || ((port < 1 || port > 65535)); then
  echo "Invalid port: '$port'." >&2
  exit 2
fi

target="$target_base/$name"
if [[ -e "$target" ]]; then
  echo "Target already exists: $target" >&2
  exit 1
fi

class_name="${name^}"

mkdir -p "$target_base"
cp -a "$template" "$target"
rm -rf "$target/target"

# Renames files and directories, deepest first.
find "$target" -depth -name '*__*' | while read -r path; do
  base="$(basename "$path")"
  renamed="${base//__service__/$name}"
  renamed="${renamed//__Service__/$class_name}"
  if [[ "$base" != "$renamed" ]]; then
    mv "$path" "$(dirname "$path")/$renamed"
  fi
done

# Replaces the placeholders in text files.
grep -rlI --null -e '__service__' -e '__Service__' -e '__port__' "$target" \
  | xargs -0 --no-run-if-empty sed -i \
      -e "s/__service__/$name/g" \
      -e "s/__Service__/$class_name/g" \
      -e "s/__port__/$port/g"

# google-java-format line wrapping depends on the service name length,
# so the generated code is formatted to pass spotless:check right away.
(cd "$target" && ./mvnw -B -q spotless:apply)

echo "Service '$name' created at $target (port $port)."
