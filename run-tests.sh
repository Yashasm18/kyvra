#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
./build.sh
exec java -cp out io.kyvra.testing.TestRunner \
  io.kyvra.tests.RespParserTest \
  io.kyvra.tests.LruEvictionTest \
  io.kyvra.tests.DataStoreTest \
  io.kyvra.tests.AofPersistenceTest \
  io.kyvra.tests.IntegrationTest
