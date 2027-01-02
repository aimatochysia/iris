#!/usr/bin/env bash
# next-version.sh patch|minor|major NOTES_FILE
# Counts up from the newest vX.Y.Z tag, prints "version=X.Y.Z" and writes what changed since then:
# the list in each commit's message (lines that start with "- "), or its first line when it has no list.
set -euo pipefail
last=$(git tag --list 'v*' --sort=-v:refname | grep -E '^v[0-9]+\.[0-9]+\.[0-9]+$' | head -n1 || true)
IFS=. read -r major minor patch <<< "${last#v}"
case "${last:+$1}" in
  '') major=0 minor=1 patch=0; [ "$1" != major ] || major=1 minor=0 ;;
  major) major=$((major + 1)) minor=0 patch=0 ;;
  minor) minor=$((minor + 1)) patch=0 ;;
  patch) patch=$((patch + 1)) ;;
  *) echo "unknown step: $1" >&2; exit 1 ;;
esac
: > "$2"
if [ -n "$last" ]; then
  for c in $(git log --no-merges --pretty=%H "$last..HEAD"); do git log -1 --pretty=%b "$c" | tr -d '\r' | grep '^- ' >> "$2" || git log -1 --pretty='- %s' "$c" >> "$2"; done
else echo 'The first release.' > "$2"; fi
[ -s "$2" ] || echo 'The same app, built again.' > "$2"
echo "version=$major.$minor.$patch"
