#!/usr/bin/env bash
# Crow's hourly job runs with a deploy key scoped to the names repository.
set -euo pipefail
[[ -n "${NAMES_GIT_TARGET:-}" ]] || exit 0
: "${NAMES_HUB_KEY:?Set the pinned public key}"
: "${NAMES_EXPORT:?Mount the hub export read-only}"

work="$(mktemp -d)"
trap 'rm -rf -- "$work"' EXIT
git clone --quiet --single-branch -- "$NAMES_GIT_TARGET" "$work/names"
shopt -s nullglob
parts=("$NAMES_EXPORT"/*.log "$NAMES_EXPORT"/*.snapshot)
(( ${#parts[@]} > 0 )) || exit 1
for part in "${parts[@]}"; do
    dest="$work/names/${part##*/}"
    [[ ! -L "$dest" ]] || exit 1
    if [[ -f "$dest" ]]; then
        # The previous published bytes are immutable, even if the hub rolls back.
        cmp -n "$(wc -c < "$dest")" "$dest" "$part"
    fi
    cp -- "$part" "$dest"
done

java -cp services/hub/build/libs/openrac-hub-1.0.0.jar com.openrac.hub.accounts.identity.NameArchive \
    "$work/names" "$NAMES_HUB_KEY" "${NAMES_ADMINS:-}"
cd "$work/names"
git add -- '*.log' '*.snapshot'
git diff --cached --quiet && exit 0
git commit -m "chore(names): copy verified public records"
git push origin HEAD
