#!/usr/bin/env bash
# Crow runs this with repository-scoped deploy credentials. The hub has none.
set -euo pipefail
[[ -n "${NAMES_GIT_TARGET:-}" ]] || exit 0
: "${NAMES_HUB_KEY:?Set the pinned public key}"
: "${NAMES_EXPORT:?Mount the hub export read-only}"

work="$(mktemp -d)"
trap 'rm -rf -- "$work"' EXIT
shopt -s nullglob
mkdir "$work/public"
for part in "$NAMES_EXPORT"/*.log "$NAMES_EXPORT"/*.snapshot; do
    [[ -f "$part" && ! -L "$part" && "${part##*/}" =~ ^[0-9]{4}-[0-9]{2}\.(log|snapshot)$ ]] || exit 1
    cp -- "$part" "$work/public/"
done
snapshots=("$work/public"/*.snapshot)
(( ${#snapshots[@]} > 0 )) || exit 1
latest="${snapshots[-1]##*/}"
latest="${latest%.snapshot}"

# Never publish unchecked data. A stable local copy covers both repositories.
java -cp services/hub/build/libs/openrac-hub-1.0.0.jar com.openrac.hub.tools.NameArchive \
    "$work/public" "$NAMES_HUB_KEY" "${NAMES_ADMINS:-}"

check_history() {
    local old part
    for old in "$1"/*.log "$1"/*.snapshot; do
        part="$work/public/${old##*/}"
        [[ -f "$old" && ! -L "$old" && -f "$part" ]] || exit 1
        # Check that every previously published byte survives a failed hub restore.
        cmp -n "$(wc -c < "$old")" "$old" "$part"
        if [[ "$old" == *.snapshot ]]; then
            cmp "$old" "$part"
        fi
    done
}

publish_names() {
    if ! git -C "$1" diff --cached --quiet; then
        git -C "$1" commit -m "chore(names): copy verified public records"
        git -C "$1" push origin HEAD
    fi
}

# Optional branches let both copies live in an existing repository.
clone_branch() {
    git clone --quiet --single-branch ${2:+--branch "$2"} -- "$1" "$3"
}

clone_branch "$NAMES_GIT_TARGET" "${NAMES_GIT_BRANCH:-}" "$work/names"
check_history "$work/names"
if [[ -n "${NAMES_ARCHIVE_TARGET:-}" ]]; then
    [[ "$NAMES_ARCHIVE_TARGET ${NAMES_ARCHIVE_BRANCH:-}" != "$NAMES_GIT_TARGET ${NAMES_GIT_BRANCH:-}" ]] || exit 1
    clone_branch "$NAMES_ARCHIVE_TARGET" "${NAMES_ARCHIVE_BRANCH:-}" "$work/archive"
    check_history "$work/archive"
fi
for part in "$work/public"/*; do
    file="${part##*/}"
    dest="$work/names"
    if [[ -d "$work/archive" && "${file%.*}" < "$latest" ]]; then
        dest="$work/archive"
        if [[ -f "$work/names/$file" ]]; then
            git -C "$work/names" rm -- "$file"
        fi
    fi
    [[ ! -L "$dest/$file" ]] || exit 1
    cp -- "$part" "$dest/$file"
    git -C "$dest" add -- "$file"
done

# Do not drop closed months from the live tree until the archive is durable.
if [[ -d "$work/archive" ]]; then
    publish_names "$work/archive"
fi
publish_names "$work/names"
