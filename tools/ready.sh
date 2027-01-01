#!/bin/bash
# Puts the finished app into the branch "upload", from where "Publish a version" (under Actions) publishes it.
#   tools/ready.sh 1.0.22 Gallery-1.0.22.apk
# The branch only ever holds this one file, without a history, and is gone after publishing.
set -e
VERSION=$1; FILE=$(realpath "$2"); cd "$(dirname "$0")/.."
grep -qx "## $VERSION" CHANGELOG.md || { echo "CHANGELOG.md doesn't say what is new in $VERSION"; exit 1; }
if [ -z "$AGAIN" ] && git ls-remote --exit-code origin refs/heads/upload > /dev/null; then
  echo "Another app is waiting to be published. Publish that one first, or set AGAIN=1 to put this one in its place."; exit 1
fi
W=$(mktemp -d); export GIT_INDEX_FILE=$W/index
printf '{"version": "%s", "file": "Gallery.apk", "sha256": "%s"}\n' "$VERSION" "$(sha256sum "$FILE" | cut -c1-64)" > "$W/ready.json"
git update-index --add --cacheinfo "100644,$(git hash-object -w --no-filters "$FILE"),Gallery.apk"
git update-index --add --cacheinfo "100644,$(git hash-object -w --no-filters "$W/ready.json"),ready.json"
COMMIT=$(git commit-tree "$(git write-tree)" -m "Gallery $VERSION, ready to be published${TAIL:+

$TAIL}")
rm -r "$W"; unset GIT_INDEX_FILE
git push --force origin "$COMMIT:refs/heads/upload"
echo "Ready: $COMMIT"
