#!/usr/bin/env bash
# Works out a release's version, commit and notes. Used by release.yml and
# development.yml; it only reads git history, so run it to preview a release:
#
#   .github/scripts/plan-release.sh candidate [X.Y.Z]   the next candidate, from HEAD
#   .github/scripts/plan-release.sh stable vX.Y.Z-rc.N  that candidate, as vX.Y.Z
#   .github/scripts/plan-release.sh notes <version>     only the notes, for HEAD
#   .github/scripts/plan-release.sh development         notes for the development build
#
# Unless given, a candidate's version is the last release's with PATCH bumped, or
# MINOR or MAJOR if a commit since then has "#minor" or "#major" in its message.
#
# Writes version, commit and notes_file as key=value lines to $GITHUB_OUTPUT when
# set, otherwise to stdout. ("notes" and "development" always go to stdout.)

set -euo pipefail

command="${1:?candidate, stable, notes or development}"
argument="${2:-}"
out="${GITHUB_OUTPUT:-}"
case "$command" in notes | development) out="" ;; esac
emit() {
    if [ -n "$out" ]; then printf '%s=%s\n' "$1" "$2" >> "$out"; else printf '%s=%s\n' "$1" "$2"; fi
}
fail() { echo "$1" >&2; exit 1; }

number='(0|[1-9][0-9]*)'
stable_version="^v$number\\.$number\\.$number$"
candidate_version="^(v$number\\.$number\\.$number)-rc\\.[1-9][0-9]*$"

# The last stable release in the history of a commit.
last_stable() {
    git describe --tags --abbrev=0 --match 'v[0-9]*.[0-9]*.[0-9]*' --exclude '*-*' "$1" 2> /dev/null || true
}

write_notes() { # version commit last-release
    local version="$1" commit="$2" last="$3" root ghidra
    root=$(dirname "$0")/..
    # "11.4.3, 12.0.4, ...", without needing jq to preview a release locally.
    ghidra=$(sed -n '/"supported"/,$s/.*"ghidra": *"\([^"]*\)".*/\1/p' \
        "$root/ghidra-versions.json" | paste -sd, - | sed 's/,/, /g')
    notes_file="${RUNNER_TEMP:-${TMPDIR:-/tmp}}/release-notes.md"
    {
        case "$version" in
            development)
                echo "The latest state of \`main\`, replaced with every change. It passed every automatic"
                echo "check, but nobody has tried it by hand: back up your Programs, or use a"
                echo "[release](https://github.com/${GITHUB_REPOSITORY:-OWNER/REPO}/releases/latest)."
                echo ;;
            *-rc.*)
                echo "**Release candidate** for ${version%-rc.*}: for trying out before it's released."
                echo ;;
        esac
        echo "For **Ghidra ${ghidra}**: download the zip named for your Ghidra. They all"
        echo "hold the same build, tested on each of those versions; only the label differs. On"
        echo "another update of one of them, take the nearest and choose **Install Anyway**."
        echo
        echo "Install: in Ghidra, **File -> Install Extensions**, add the zip below, restart,"
        echo "then enable **Knowledge Base Plugin** under **File -> Configure** in the CodeBrowser."
        echo
        echo "GhidraKB is beta software -- back up any Program you care about before upgrading."
        echo
        echo "To check that a download is what this repository built, compare it with"
        echo "\`SHA256SUMS\`, or run \`gh attestation verify <zip> --repo ${GITHUB_REPOSITORY:-OWNER/REPO}\`."
        case "$version" in
            *-rc.*)
                echo
                echo "## Checklist"
                echo
                cat "$root/release-checklist.md" ;;
        esac
        echo
        echo "## Changes${last:+ since $last}"
        echo
        git log --no-merges --format='- %s (%h)' "${last:+$last..}$commit"
        if [ -n "$last" ] && [ "$version" != development ]; then
            echo
            echo "**Full changelog**: https://github.com/${GITHUB_REPOSITORY:-OWNER/REPO}/compare/${last}...${version}"
        fi
    } > "$notes_file"
}

case "$command" in
    development)
        write_notes development HEAD "$(last_stable HEAD)" ;;

    notes)
        [ -n "$argument" ] || fail "Notes for which version?"
        write_notes "$argument" HEAD "$(last_stable HEAD)" ;;

    candidate)
        last=$(last_stable HEAD)
        range="${last:+$last..}HEAD"
        [ -n "$(git rev-list "$range")" ] || fail "HEAD is already released as $last."
        if [ -n "$argument" ]; then
            target="v${argument#v}"
            [[ "$target" =~ $stable_version ]] || fail "Not a version: $argument (it should look like 1.0.0)"
        else
            IFS=. read -r major minor patch <<< "${last#v}"
            : "${major:=0}" "${minor:=0}" "${patch:=0}"
            messages=$(git log --format=%B "$range")
            if grep -q '#major' <<< "$messages"; then
                target="v$((major + 1)).0.0"
            elif grep -q '#minor' <<< "$messages"; then
                target="v${major}.$((minor + 1)).0"
            else
                target="v${major}.${minor}.$((patch + 1))"
            fi
        fi
        if git rev-parse -q --verify "refs/tags/$target" > /dev/null; then
            fail "$target is already released."
        fi
        latest=$(git tag --list "$target-rc.*" | sed 's/.*-rc\.//' | sort -n | tail -1)
        version="$target-rc.$((${latest:-0} + 1))"
        write_notes "$version" HEAD "$last"
        emit version "$version"
        emit commit "$(git rev-parse HEAD)" ;;

    stable)
        [[ "$argument" =~ $candidate_version ]] || fail "Which candidate? (e.g. v1.0.0-rc.2)"
        version="${BASH_REMATCH[1]}"
        commit=$(git rev-parse -q --verify "refs/tags/$argument^{commit}") || fail "There's no $argument."
        if git rev-parse -q --verify "refs/tags/$version" > /dev/null; then
            fail "$version is already released."
        fi
        latest=$(git tag --list "$version-rc.*" | sed 's/.*-rc\.//' | sort -n | tail -1)
        [ "$argument" = "$version-rc.$latest" ] || fail "There's a newer candidate: $version-rc.$latest"
        write_notes "$version" "$commit" "$(last_stable "$commit")"
        emit version "$version"
        emit commit "$commit" ;;

    *) fail "Unknown: $command" ;;
esac
emit notes_file "$notes_file"
