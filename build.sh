#!/usr/bin/env bash
# Compile everything into out/ — no build tool, no dependencies, just javac.
set -euo pipefail
cd "$(dirname "$0")"
rm -rf out
find src -name '*.java' > /tmp/kyvra-sources.txt
javac -d out @/tmp/kyvra-sources.txt
echo "kyvra: compiled $(wc -l < /tmp/kyvra-sources.txt) files into out/"
