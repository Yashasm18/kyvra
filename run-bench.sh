#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
[ -d out ] || ./build.sh
# args: [host] [port] [clients] [requestsPerClient] [valueBytes]
exec java -cp out io.kyvra.bench.KyvraBench "$@"
