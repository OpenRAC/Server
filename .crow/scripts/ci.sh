#!/usr/bin/env bash
# The jobs of the Crow workflows (.crow/*.yaml): ci.sh build | smoke | checks | release
# Each step is a new container, so a job installs what its image lacks.
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/../.."

# The clone step may run as another user, and git refuses such a checkout.
export GIT_CONFIG_COUNT=1 GIT_CONFIG_KEY_0=safe.directory GIT_CONFIG_VALUE_0='*'

install() {
    apt-get update -qq
    DEBIAN_FRONTEND=noninteractive apt-get install -y -qq --no-install-recommends "$@" > /dev/null
}

# Maven Central turns busy addresses away, so a failed build gets two more tries at its downloads.
gradle() {
    local wait
    for wait in 30 90; do
        ./gradlew --no-daemon --console=plain --quiet classes testClasses && break
        sleep "$wait"
    done
    ./gradlew --no-daemon --console=plain "$@"
}

job_build() {
    install python3
    gradle build :hub:buildHubJar :api:buildApiJar :server:buildServerJar
    # The PostgreSQL tests skip themselves without a database, which must not pass.
    python3 scripts/check_tests_ran.py services/*/build/test-results/*/TEST-*.xml
}

# A hub and a game server as the compose file runs them, then a client's first steps against both.
job_smoke() {
    install python3 openssl postgresql-client
    PGPASSWORD=$TEST_DATABASE_PASSWORD psql -q -h "${PGHOST:-postgres}" -U openrac -d openrac_test -c "CREATE DATABASE openrac"

    local run
    run=$(mktemp -d)
    mkdir "$run/hub" "$run/server"
    # No settings beside the jars: each one starts on the defaults it carries.
    cp services/hub/build/libs/openrac-hub-1.0.0.jar "$run/hub/hub.jar"
    cp services/server/build/libs/openrac-server-1.0.0.jar "$run/server/server.jar"

    trap 'status=$?; [ $status -eq 0 ] || tail -n 100 "'"$run"'"/*/log; kill $(jobs -p) 2> /dev/null; exit $status' EXIT

    (cd "$run/hub" && DATABASE_URL=jdbc:postgresql://${PGHOST:-postgres}:5432/openrac DATABASE_USER=openrac DATABASE_PASSWORD=openrac \
        exec java -jar hub.jar > log 2>&1) &
    wait_for "$run/hub/data/tls/hub/public/cert.pem"

    local pin
    pin=$(tail -c 32 "$run/hub/data/tls/hub/identity.pub" | od -An -tx1 | tr -d ' \n')
    [ "${#pin}" -eq 64 ]

    (cd "$run/server" && MODE=region DATABASE_URL='' HUB_ADDRESS=localhost:7177 HUB_TLS_CERT="$run/hub/data/tls/hub/public/cert.pem" \
        NAMES_HUB_KEY=$pin NAMES_INDEX=data/names.mv exec java -jar server.jar > log 2>&1) &
    wait_for "$run/server/data/tls/server/public/cert.pem"

    python3 scripts/smoke_test.py --wait 90 --hub-cert "$run/hub/data/tls/hub/public/cert.pem" \
        --server-cert "$run/server/data/tls/server/public/cert.pem"
}

wait_for() {
    local try
    for try in $(seq 1 120); do
        [ -s "$1" ] && return 0
        sleep 1
    done
    echo "$1 did not appear in $try seconds" >&2
    return 1
}

job_checks() {
    git fetch -q origin master
    python3 scripts/check_conventions.py --base origin/master --commits origin/master..HEAD
    python3 scripts/check_conventions.py --all
    python3 scripts/check_links.py
}

job_release() {
    local tag=${CI_COMMIT_TAG:?a release needs a tag} api="${CI_FORGE_URL:?}/api/v1/repos/$CI_REPO" id file
    install python3 curl
    gradle build :hub:buildHubJar :server:buildServerJar
    python3 scripts/check_tests_ran.py services/*/build/test-results/*/TEST-*.xml

    mkdir dist
    cp services/hub/build/libs/openrac-hub-1.0.0.jar "dist/openrac-hub-${tag#v}.jar"
    cp services/server/build/libs/openrac-server-1.0.0.jar "dist/openrac-server-${tag#v}.jar"
    (cd dist && sha256sum -- *.jar > SHA256SUMS && cat SHA256SUMS)

    # The token goes in a file only this step reads, never on a command line.
    (umask 077 && printf 'header = "Authorization: token %s"\n' "$FORGEJO_REPO_TOKEN" > /tmp/curlrc)
    id=$(curl -sSf -K /tmp/curlrc -H 'Content-Type: application/json' -d "{\"tag_name\":\"$tag\",\"name\":\"$tag\"}" "$api/releases" \
        | python3 -c 'import json, sys; print(json.load(sys.stdin)["id"])')
    for file in dist/*; do
        curl -sSf -K /tmp/curlrc -F "attachment=@$file" "$api/releases/$id/assets?name=${file##*/}" > /dev/null
    done
}

case ${1:-} in
    build | smoke | checks | release) "job_$1" ;;
    *) echo "usage: ci.sh build | smoke | checks | release" >&2; exit 2 ;;
esac
