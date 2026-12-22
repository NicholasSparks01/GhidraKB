#!/usr/bin/env bash
# Whether everything passed: the "All checks" job, which main requires.
#
# RESULTS is that job's `needs`, as JSON. "dependencies" may be skipped, as it's for
# pull requests. And in a pull request, the macOS job may have been cancelled before
# it began: GitHub sometimes has no Mac for a job, and gives up after 15 minutes.
# One that ran must have passed, and a build is only published if it did.
set -euo pipefail

jq -r 'to_entries[] | "\(.key): \(.value.result)"' <<< "$RESULTS"
failed=$(jq -r 'to_entries[] | select(.value.result != "success"
    and (.key != "dependencies" or .value.result != "skipped")) | .key' <<< "$RESULTS")
[ -n "$failed" ] || exit 0

if [ "$failed" = system ] && [ "$GITHUB_EVENT_NAME" = pull_request ]; then
    # What's wrong in there: nothing but a Mac that never came?
    wrong=$(gh api "repos/$GITHUB_REPOSITORY/actions/runs/$GITHUB_RUN_ID/jobs?per_page=100" --jq '
        .jobs[] | select(.name != "All checks" and .status == "completed" and .conclusion != "success" and .conclusion != "skipped")
        | if .name == "test (macOS)" and .conclusion == "cancelled" and (.runner_name // "") == ""
          then "no Mac" else .name end')
    if [ "$wrong" = "no Mac" ]; then
        echo "::warning::Not tested on macOS: GitHub had no machine for it. Re-run that job to try again."
        exit 0
    fi
fi
echo "Not everything passed: $failed" | tr '\n' ' ' >&2
exit 1
