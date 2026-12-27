#!/usr/bin/env bash
# Keeps one issue about releases that didn't go out. Usage: scripts/release-issue.sh failed | waiting | out "<what to say>"
#   failed   opens the issue, or comments on the open one
#   waiting  opens the issue unless it is open already
#   out      closes the open one
set -euo pipefail
export TITLE="An Ouro UI for Android release didn't go out by itself"
issue="$(gh issue list --state open --limit 300 --json number,title --jq '[.[] | select(.title == env.TITLE)][0].number // empty')"
case "$1:$issue" in
  failed: | waiting:) gh issue create --title "$TITLE" --body "$2" ;;
  failed:*) gh issue comment "$issue" --body "$2" ;;
  out:?*) gh issue close "$issue" --comment "$2" ;;
  waiting:* | out:) ;;
  *) echo "usage: scripts/release-issue.sh failed | waiting | out <what to say>" >&2; exit 2 ;;
esac
