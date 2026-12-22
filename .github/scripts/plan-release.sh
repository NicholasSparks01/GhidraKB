#!/usr/bin/env bash
# Decides whether the commit at HEAD should become a GitHub Release, and with
# what version and notes. Used by the "release" job in build-and-release.yml;
# safe to run locally (it only reads git history) to preview the next release:
#
#   .github/scripts/plan-release.sh
#
# Rules:
#   - Versions are vMAJOR.MINOR.PATCH tags. The first release is v0.1.0.
#   - Each release bumps PATCH, unless a commit since the last release
#     contains "#minor" or "#major" in its message.
#   - No release if nothing that ships changed since the last release (only
#     *.md, LICENSE, .github/, .gitattributes or .gitignore), or if the
#     commit message at HEAD contains "[skip release]". Skipped changes are
#     included in the next release's notes.
#
# Writes release=true|false, reason, version and notes_file as key=value
# lines to $GITHUB_OUTPUT when set, otherwise to stdout.

set -euo pipefail

out="${GITHUB_OUTPUT:-/dev/stdout}"
emit() { printf '%s=%s\n' "$1" "$2" >> "$out"; }
skip() { emit release false; emit reason "$1"; exit 0; }

last_tag=$(git describe --tags --abbrev=0 --match 'v[0-9]*.[0-9]*.[0-9]*' HEAD 2>/dev/null || true)
if [ -n "$last_tag" ]; then
    range="$last_tag..HEAD"
else
    range="HEAD"
fi

if [ -z "$(git rev-list "$range")" ]; then
    skip "HEAD is already released as $last_tag"
fi

if git log -1 --format=%B HEAD | grep -qiF '[skip release]'; then
    skip "HEAD commit message contains [skip release]"
fi

if [ -n "$last_tag" ]; then
    changed=$(git diff --name-only "$last_tag" HEAD)
else
    changed=$(git ls-files)
fi
shipping=$(printf '%s\n' "$changed" \
    | grep -Ev '(\.md$|^LICENSE$|^\.github/|^\.gitattributes$|^\.gitignore$)' || true)
if [ -z "$shipping" ]; then
    skip "only docs/CI files changed since ${last_tag:-the start}"
fi

messages=$(git log --format=%B "$range")
if [ -z "$last_tag" ]; then
    version="v0.1.0"
else
    IFS=. read -r major minor patch <<< "${last_tag#v}"
    if grep -q '#major' <<< "$messages"; then
        version="v$((major + 1)).0.0"
    elif grep -q '#minor' <<< "$messages"; then
        version="v${major}.$((minor + 1)).0"
    else
        version="v${major}.${minor}.$((patch + 1))"
    fi
fi

if git rev-parse -q --verify "refs/tags/$version" > /dev/null; then
    skip "tag $version already exists"
fi

# "11.4.3, 12.0.4, ...", without needing jq to preview a release locally.
ghidra_versions=$(sed -n '/"supported"/,$s/.*"ghidra": *"\([^"]*\)".*/\1/p' \
    "$(dirname "$0")/../ghidra-versions.json" | paste -sd, - | sed 's/,/, /g')

notes_file="${RUNNER_TEMP:-${TMPDIR:-/tmp}}/release-notes.md"
{
    echo "For **Ghidra ${ghidra_versions}**: download the zip named for your Ghidra. They all"
    echo "hold the same build, tested on each of those versions; only the label differs. On"
    echo "another update of one of them, take the nearest and choose **Install Anyway**."
    echo
    echo "Install: in Ghidra, **File -> Install Extensions**, add the zip below, restart,"
    echo "then enable **Knowledge Base Plugin** under **File -> Configure** in the CodeBrowser."
    echo
    echo "GhidraKB is beta software -- back up any Program you care about before upgrading."
    echo
    echo "## Changes"
    echo
    git log --no-merges --format='- %s (%h)' "$range"
    if [ -n "$last_tag" ]; then
        echo
        echo "**Full changelog**: https://github.com/${GITHUB_REPOSITORY:-OWNER/REPO}/compare/${last_tag}...${version}"
    fi
} > "$notes_file"

emit release true
emit reason "changes since ${last_tag:-the start}"
emit version "$version"
emit notes_file "$notes_file"
