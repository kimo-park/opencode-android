#!/usr/bin/env bash
# Host-only behavior checks. This does not test Android, seccomp, or Bun integration.
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
"${CC:-cc}" -std=c11 -D_GNU_SOURCE -Wall -Wextra -Werror -c "$root/app/src/main/cpp/oc_shim.c" -o "$work/oc_shim.o"
"${CC:-cc}" -std=c11 -Wall -Wextra -Werror "$root/app/src/test/native/oc_shim_test.c" "$work/oc_shim.o" -o "$work/oc_shim_test"
"$work/oc_shim_test"
