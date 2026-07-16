#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
[ -d out ] || ./build.sh
exec java -cp out io.kyvra.cli.KyvraCli "$@"
