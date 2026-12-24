#!/usr/bin/env bash
set -euo pipefail

archive=$(realpath "${1:?Usage: smoke.sh /path/to/montysolr-<tag>.tgz}")
bundle=$(basename "$archive" .tgz)
work=$(mktemp -d)
port=${SOLR_SMOKE_PORT:-18983}
core=collection1

stop_solr() {
    if [[ -n ${pid:-} ]]; then
        kill "$pid" 2>/dev/null || true
        wait "$pid" 2>/dev/null || true
        unset pid
    fi
}

cleanup() {
    local status=$?
    stop_solr
    if (( status != 0 )) && [[ -f "$work/solr.log" ]]; then
        cat "$work/solr.log" >&2
    fi
    rm -rf -- "$work"
}
trap cleanup EXIT

request() {
    curl -q --noproxy '*' --fail --silent --show-error --max-time 10 "$@"
}

start_solr() {
    local attempt
    base=http://127.0.0.1:$1/solr
    # Do not load settings, Java options, or a Solr home from a developer's session.
    env -i PATH="$PATH" HOME="$work" JAVA_HOME="${JAVA_HOME:-}" SOLR_INCLUDE="$PWD/bin/solr.in.sh" \
        bin/solr start -f -p "$1" -m 512m >> "$work/solr.log" 2>&1 &
    pid=$!
    for ((attempt=0; attempt<60; attempt++)); do
        kill -0 "$pid" || return 1
        if request "$base/admin/cores?action=STATUS&core=$core&indexInfo=false" 2>/dev/null |
            jq -e --arg core "$core" --arg instance "$PWD/server/solr/$core" \
                '.status[$core].instanceDir | strings | rtrimstr("/") == $instance' >/dev/null; then
            return 0
        fi
        sleep 1
    done
    printf 'Timed out waiting for the unpacked Solr core\\n' >&2
    return 1
}

query() {
    local q=$1
    shift
    request --get --data-urlencode "q=$q" "$@" "$base/$core/select"
}

(cd "$(dirname "$archive")" && sha512sum -c "$bundle.tgz.sha512")
tar -xzf "$archive" -C "$work"
cd "$work/$bundle"
start_solr "$port"
query '*:*' | jq -e '.response.numFound == 0'
request -H 'Content-Type: application/json' --data '[
    {"id":"1","bibcode":"2026TEST.....1....1X","title":"montysolrsmoke","citation":["2026TEST.....1....2X"]},
    {"id":"2","bibcode":"2026TEST.....1....2X","title":"citing paper"}
]' "$base/$core/update?commit=true" | jq -e '.responseHeader.status == 0'
query 'title:montysolrsmoke' | jq -e '[.response.docs[].id] == ["1"]'
query 'title:montysolrsmoke' --data 'wt=xslt' --data 'tr=example.xsl' > "$work/results.html"
grep -Fi 'Solr search results (1 documents)' "$work/results.html"

stop_solr
# Restart against the same index without waiting for the first port to become reusable.
start_solr "$((port + 1))"
query 'citations(bibcode:2026TEST.....1....1X)' | jq -e '[.response.docs[].id] == ["2"]'
