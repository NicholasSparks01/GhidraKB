#!/usr/bin/env bash
# Runs MCP's own conformance tests on the server for AI agents, for each protocol
# version it speaks, and then connects MCP's Inspector as people would.
#
#   mcp-check.sh [GhidraKB.jar]      (without: what's compiled here)
#
# expected-<version>.yml lists what doesn't apply: it has tools, but no resources
# or prompts. It fails too if something on that list starts to pass.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/../../.." && pwd)
work=$(mktemp -d)
token=kb_for_testing_only
trap 'kill $(jobs -p) 2>/dev/null || true' EXIT

(cd "$here" && npm ci --ignore-scripts --no-audit --no-fund)

(cd "$root" && ./gradlew mcpTestServer -PmcpPort=8418 "-PmcpToken=$token" -PmcpConformance \
  ${1:+"-PkbJar=$1"} --console=plain) > "$work/server.txt" 2>&1 &
node "$here/with-token.mjs" 8419 8418 "$token" > "$work/proxy.txt" 2>&1 &
for _ in $(seq 120); do
  grep -q READY "$work/server.txt" && grep -q READY "$work/proxy.txt" && break
  sleep 1
done
grep READY "$work/server.txt" || { cat "$work/server.txt" "$work/proxy.txt"; exit 1; }

failed=0
for version in 2026-07-28 2025-11-25; do
  echo "::group::Conformance, $version"
  "$here/node_modules/.bin/conformance" server --url http://127.0.0.1:8419/mcp --spec-version "$version" \
    --expected-failures "$here/expected-$version.yml" -o "$work/$version" || failed=1
  node "$here/failed-checks.mjs" "$work/$version"
  echo "::endgroup::"
done

echo "::group::Inspector"
inspector() {
  "$here/node_modules/.bin/mcp-inspector" --cli --transport http --server-url http://127.0.0.1:8418/mcp "$@"
}
inspector --header "Authorization: Bearer $token" --method tools/list > "$work/tools.txt" || failed=1
grep -q kb_read_page "$work/tools.txt" || { cat "$work/tools.txt"; failed=1; }
inspector --header "Authorization: Bearer $token" --method tools/call --tool-name kb_read_page \
  --tool-arg "page=Firmware header" > "$work/page.txt" || failed=1
grep -q "CRC-32 with the seed 0x1D0F" "$work/page.txt" || { cat "$work/page.txt"; failed=1; }
inspector --header "Authorization: Bearer $token" --method tools/call --tool-name kb_propose_page \
  --tool-arg "title=Clock" "text=[[function:main]] sets it up." "reason=It isn't written down" \
  > "$work/proposed.txt" || failed=1
grep -q "Nothing has changed yet" "$work/proposed.txt" || { cat "$work/proposed.txt"; failed=1; }
if inspector --header "Authorization: Bearer wrong" --method tools/list > "$work/wrong.txt" 2>&1; then
  echo "It let someone in without the token"
  failed=1
fi
echo "::endgroup::"
grep CALL "$work/server.txt" | tail -5
exit $failed
