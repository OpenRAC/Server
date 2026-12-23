#!/usr/bin/env bash
# Run one of the API's command-line tools from the built jar, in a checkout or in the image.
# Usage: scripts/run_tool.sh CLASS [ARGUMENT...], a class of com.openrac.api.tools
set -euo pipefail
cd "$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
jar="services/api/build/libs/openrac-api-1.0.0.jar"

# The image keeps the jar beside its scripts.
if [[ -f /app/api.jar && "$PWD" == /app ]]; then
    jar=/app/api.jar
fi

if [[ ! -f "$jar" ]]; then
    echo "Build the CLI with ./gradlew :api:buildApiJar first." >&2
    exit 1
fi

tool="$1"
shift
exec java -cp "$jar" "com.openrac.api.tools.$tool" "$@"
