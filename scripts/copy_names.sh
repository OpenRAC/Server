#!/usr/bin/env bash
# Crow runs this with the bot's git credentials. The hub has none.
set -euo pipefail
[[ -n "${NAMES_GIT_TARGET:-}" ]] || exit 0
: "${NAMES_HUB_KEY:?Set the pinned public key}"
[[ -n "${NAMES_EXPORT_URL:-}${NAMES_EXPORT:-}" ]] || { echo "Set NAMES_EXPORT_URL or NAMES_EXPORT" >&2; exit 1; }

work="$(mktemp -d)"
trap 'rm -rf -- "$work"' EXIT
shopt -s nullglob
part_name='^[0-9]{4}-[0-9]{2}\.(log|snapshot)$'

# Optional branches let both copies live in an existing repository.
clone_branch() {
    git clone --quiet --single-branch ${2:+--branch "$2"} -- "$1" "$3"
}

clone_branch "$NAMES_GIT_TARGET" "${NAMES_GIT_BRANCH:-}" "$work/names"
if [[ -n "${NAMES_ARCHIVE_TARGET:-}" ]]; then
    [[ "$NAMES_ARCHIVE_TARGET ${NAMES_ARCHIVE_BRANCH:-}" != "$NAMES_GIT_TARGET ${NAMES_GIT_BRANCH:-}" ]] || exit 1
    clone_branch "$NAMES_ARCHIVE_TARGET" "${NAMES_ARCHIVE_BRANCH:-}" "$work/archive"
fi

# The download is not trusted: hashes catch a torn copy, signatures catch the rest.
fetch() {
    curl --fail --silent --show-error --proto =https --max-redirs 0 \
        --connect-timeout 20 --max-time 600 --max-filesize "$2" \
        --header "Cache-Control: no-cache" --output "$3" -- "${NAMES_EXPORT_URL%/}/$1"
}

download_export() {
    local hash size file have attempt
    for attempt in 1 2 3; do
        (( attempt == 1 )) || sleep 30
        rm -rf -- "$work/public" && mkdir "$work/public"
        fetch index.txt 1048576 "$work/index.txt" || continue
        while read -r hash size file; do
            [[ "$hash" =~ ^[0-9a-f]{64}$ && "$size" =~ ^[0-9]{1,10}$ && "$file" =~ $part_name ]] || exit 1
            # Unchanged months come from git, so only new data is downloaded.
            for have in "$work/names/$file" "$work/archive/$file" ""; do
                [[ -n "$have" && -f "$have" && ! -L "$have" ]] || continue
                [[ "$(sha256sum < "$have")" == "$hash  -" ]] && cp -- "$have" "$work/public/$file" && break
            done
            [[ -f "$work/public/$file" ]] || fetch "$file" "$((size + 1))" "$work/public/$file" || continue 2
            [[ "$(sha256sum < "$work/public/$file")" == "$hash  -" ]] || continue 2
        done < "$work/index.txt"
        return 0
    done
    echo "The export changed or failed during every download" >&2
    exit 1
}

if [[ -n "${NAMES_EXPORT_URL:-}" ]]; then
    download_export
else
    mkdir "$work/public"
    for part in "$NAMES_EXPORT"/*.log "$NAMES_EXPORT"/*.snapshot; do
        [[ -f "$part" && ! -L "$part" && "${part##*/}" =~ $part_name ]] || exit 1
        cp -- "$part" "$work/public/"
    done
fi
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

check_history "$work/names"
[[ ! -d "$work/archive" ]] || check_history "$work/archive"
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
