#!/usr/bin/env bash
set -euo pipefail

bundle=${1:?Usage: build.sh montysolr-<tag>}
if [[ ! $bundle =~ ^montysolr-[a-zA-Z0-9][a-zA-Z0-9._-]*$ ]]; then
    printf 'Invalid bundle name: %s\n' "$bundle" >&2
    exit 1
fi
cd "$(dirname "$0")/../.."
./gradlew --no-daemon --console=plain :deploy:stageStandaloneRelease
inputs=$PWD/deploy/build/standalone-inputs
output=$PWD/deploy/build/standalone
mkdir -p "$output"
work=$(mktemp -d "$output/.assemble.XXXXXXXX")
trap 'rm -rf -- "$work"' EXIT

fail() {
    printf '%s\n' "$*" >&2
    exit 1
}

shopt -s nullglob
solr_core=("$inputs"/solr-core-*.jar)
lucene_core=("$inputs"/lucene-core-*.jar)
[[ ${#solr_core[@]} == 1 && ${#lucene_core[@]} == 1 ]] || fail 'Expected one resolved solr-core and lucene-core jar'
solr_version=${solr_core[0]##*/solr-core-}
solr_version=${solr_version%.jar}
lucene_version=${lucene_core[0]##*/lucene-core-}
lucene_version=${lucene_version%.jar}
upstream=solr-$solr_version
archive=$upstream.tgz
printf 'Building %s with Solr %s and Lucene %s\n' "$bundle" "$solr_version" "$lucene_version"

fetch_solr() {
    local base=$1 expected actual
    local -a download=(curl --fail --silent --show-error --location --connect-timeout 15 --retry 2)
    "${download[@]}" --max-time 30 --output "$work/$archive.sha512" "$base/$solr_version/$archive.sha512" || return 1
    "${download[@]}" --max-time 30 --output "$work/$archive.asc" "$base/$solr_version/$archive.asc" || return 1
    "${download[@]}" --max-time 720 --retry-max-time 720 --output "$work/$archive" "$base/$solr_version/$archive" || return 1
    # Apache checksum files may not have a trailing newline.
    expected=$(awk 'NR == 1 { print $1 }' "$work/$archive.sha512")
    actual=$(sha512sum "$work/$archive")
    [[ $expected =~ ^[[:xdigit:]]{128}$ && ${actual%% *} == "${expected,,}" ]] || fail "SHA-512 mismatch for $archive"
}

if [[ -n ${SOLR_DOWNLOAD_BASE_URL:-} ]]; then
    fetch_solr "$SOLR_DOWNLOAD_BASE_URL" || fail "Could not download $archive"
else
    fetch_solr https://dlcdn.apache.org/solr/solr || fetch_solr https://archive.apache.org/dist/solr/solr || fail "Could not download $archive"
fi

# Authenticate the entire upstream distribution before extraction. Fetch updated
# public keys from Apache, but only accept signers explicitly pinned in this checkout.
curl --fail --silent --show-error --location --proto '=https' --proto-redir '=https' \
    --connect-timeout 15 --max-time 30 --retry 2 --output "$work/solr.KEYS" https://downloads.apache.org/solr/KEYS
mkdir -m 700 "$work/gnupg"
gpg=(gpg --no-options --batch --homedir "$work/gnupg" --no-auto-key-retrieve --no-auto-key-import)
"${gpg[@]}" --quiet --import "$work/solr.KEYS"
"${gpg[@]}" --assert-signer "$PWD/deploy/standalone/solr-release-signers.txt" \
    --verify "$work/$archive.asc" "$work/$archive" || fail "Unverified Apache Solr signature for $archive"

tar -xzf "$work/$archive" --no-same-owner -C "$work"
install_dir=$work/$bundle
mv "$work/$upstream" "$install_dir"

# Keep upstream Solr/Lucene on the server classpath. A mismatch needs a dependency
# update, not a second copy of a Solr or Lucene jar in the extension directory.
server_lib=$install_dir/server/solr-webapp/webapp/WEB-INF/lib
for jar in "$inputs"/{solr,lucene}-*.jar; do
    [[ -f "$server_lib/${jar##*/}" ]] || fail "Solr $solr_version does not provide ${jar##*/} on its server classpath"
done
[[ -f "$install_dir/modules/scripting/lib/solr-scripting-$solr_version.jar" ]] || fail 'Solr scripting module is missing from the distribution'

solr_home=$install_dir/server/solr
overlay=deploy/adsabs/server/solr/collection1
core=$solr_home/collection1
mkdir -p "$core" "$solr_home/lib"
cp -a "$overlay/conf" "$core/"
mv "$core/conf/core.properties" "$core/"
cp -a "$overlay/xslt" "$core/conf/"
# These are the extension dependencies not already provided by upstream Solr.
cp "$inputs/montysolr.jar" "$inputs"/antlr-runtime-*.jar "$inputs"/anyascii-*.jar "$solr_home/lib/"
cp LICENSE.txt "$install_dir/MONTYSOLR-LICENSE.txt"
cp deploy/standalone/antlr3-LICENSE.txt "$install_dir/licenses/antlr3-LICENSE.txt"

# Use stock Jetty and logging configuration rather than the site-specific ADS profile.
cat >> "$install_dir/bin/solr.in.sh" <<'PROFILE'

# Montysolr standalone defaults. Override host/modules via the environment and
# override Java properties with -D options passed to bin/solr start.
SOLR_JETTY_HOST=${SOLR_JETTY_HOST:-127.0.0.1}
SOLR_MODULES=scripting${SOLR_MODULES:+,$SOLR_MODULES}
SOLR_OPTS="-Dmontysolr.coordinate=false -Dmontysolr.warmSearcher=false ${SOLR_OPTS:-}"
PROFILE

tar -I 'gzip -1' -cf "$work/$bundle.tgz" -C "$work" "$bundle"
(cd "$work" && sha512sum "$bundle.tgz" > "$bundle.tgz.sha512")
mv "$work/$bundle.tgz" "$work/$bundle.tgz.sha512" "$output/"
printf 'Assembled %s/%s.tgz\n' "$output" "$bundle"
