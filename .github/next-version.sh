#!/usr/bin/env bash
# next-version.sh patch|minor|major NOTES_FILE
# Counts up from the newest vX.Y.Z tag, prints "version=X.Y.Z" and writes what changed since then.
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
if [ -n "$last" ]; then git log --no-merges --pretty='- %s' "$last..HEAD" | head -n 30 > "$2"; else echo 'The first release.' > "$2"; fi
[ -s "$2" ] || echo 'The same app, built again.' > "$2"
echo "version=$major.$minor.$patch"
