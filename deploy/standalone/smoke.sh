#!/usr/bin/env bash
set -euo pipefail

archive=$(realpath "${1:?Usage: smoke.sh /path/to/montysolr-<tag>.tgz}")
bundle=$(basename "$archive" .tgz)
work=$(mktemp -d)
port=${SOLR_SMOKE_PORT:-18983}
base=http://127.0.0.1:$port/solr/collection1

cleanup() {
    local status=$?
    if [[ -n ${pid:-} ]]; then
        kill "$pid" 2>/dev/null || true
        wait "$pid" 2>/dev/null || true
    fi
    if (( status != 0 )) && [[ -f "$work/solr.log" ]]; then
        cat "$work/solr.log" >&2
    fi
    rm -rf -- "$work"
}
trap cleanup EXIT

(cd "$(dirname "$archive")" && sha512sum -c "$bundle.tgz.sha512")
tar -xzf "$archive" -C "$work"
cd "$work/$bundle"
bin/solr start -f -p "$port" -m 512m > "$work/solr.log" 2>&1 &
pid=$!

query() {
    curl --fail --silent --show-error --max-time 5 --get --data-urlencode 'q=title:montysolrsmoke' "$@" "$base/select"
}

for ((attempt=0; attempt<60; attempt++)); do
    kill -0 "$pid"
    if query >/dev/null 2>&1; then
        break
    fi
    sleep 1
done
query | jq -e '.response.numFound == 0'
curl --fail --silent --show-error --max-time 10 \
    -H 'Content-Type: application/json' \
    --data '[{"id":"1","bibcode":"2026TEST.....1....1X","title":"montysolrsmoke"}]' \
    "$base/update?commit=true" | jq -e '.responseHeader.status == 0'
query | jq -e '[.response.docs[].id] == ["1"]'
query --data 'wt=xslt' --data 'tr=example.xsl' > "$work/results.html"
grep -Fi 'Solr search results (1 documents)' "$work/results.html"
