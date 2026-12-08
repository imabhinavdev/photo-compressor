#!/usr/bin/env bash
#
# Tag HEAD, push the branch and tag to origin, and publish a GitHub Release with the APK attached.
# Called by .githooks/post-commit; safe to re-run by hand if a step failed (each step is idempotent).
#
# Needs the GitHub CLI (`gh`), logged in: `gh auth login`.

set -euo pipefail

ROOT="$(git rev-parse --show-toplevel)"
GIT_DIR="$(git rev-parse --absolute-git-dir)"
cd "$ROOT"

MARKER="$GIT_DIR/release-pending"

say() { printf '\033[1;36m[release]\033[0m %s\n' "$*"; }
die() { printf '\033[1;31m[release]\033[0m %s\n' "$*" >&2; exit 1; }

[[ -f "$MARKER" ]] || die "No pending release ($MARKER is missing). Commit on a release branch to create one."

prop() { grep -E "^$1=" "$MARKER" | head -1 | cut -d= -f2-; }
VERSION_NAME="$(prop VERSION_NAME)"
APK="$(prop APK)"
BRANCH="$(prop BRANCH)"
TAG="v$VERSION_NAME"
REMOTE="${RELEASE_REMOTE:-origin}"

[[ -f "$APK" ]] || die "APK not found at $APK."
command -v gh >/dev/null || die "GitHub CLI (gh) is not installed. Install it: https://cli.github.com"
gh auth status >/dev/null 2>&1 || die "GitHub CLI is not logged in. Run: gh auth login"

# 1. Tag the release commit (the commit that contains this version).
if git rev-parse -q --verify "refs/tags/$TAG" >/dev/null; then
  say "Tag $TAG already exists."
else
  git tag -a "$TAG" -m "Photo Compressor $TAG" HEAD
  say "Tagged HEAD as $TAG."
fi

# 2. Push branch and tag.
say "Pushing $BRANCH and $TAG to $REMOTE..."
git push --set-upstream "$REMOTE" "$BRANCH"
git push "$REMOTE" "refs/tags/$TAG"

# 3. Publish the GitHub Release with the APK.
if gh release view "$TAG" >/dev/null 2>&1; then
  say "Release $TAG exists, uploading the APK again."
  gh release upload "$TAG" "$APK" --clobber
else
  gh release create "$TAG" "$APK#Photo Compressor $TAG (APK)" \
    --verify-tag \
    --title "Photo Compressor $TAG" \
    --generate-notes
fi

rm -f "$MARKER"
say "Published: $(gh release view "$TAG" --json url --jq .url)"
