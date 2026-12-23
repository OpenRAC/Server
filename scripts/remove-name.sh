#!/usr/bin/env bash
set -euo pipefail
cd "$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
jar="services/api/build/libs/openrac-api-1.0.0.jar"
if [[ -f /app/api.jar && "$PWD" == /app ]]; then
    jar=/app/api.jar
fi
if [[ ! -f "$jar" ]]; then
    echo "Build the CLI with ./gradlew :api:buildApiJar first." >&2
    exit 1
fi
exec java -cp "$jar" com.openrac.api.RemoveName "$@"
