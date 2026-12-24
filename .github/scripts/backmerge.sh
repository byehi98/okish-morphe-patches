#!/usr/bin/env bash
# Back-merge main into dev after a stable release.
#
# Replacement for @cleyrop-org/semantic-release-backmerge, which imports
# semantic-release internal modules removed in v26. Behaviour matches the
# previous configuration:
#   backmergeBranches: [{ from: "main", to: "dev" }]
#   clearWorkspace: true
#   backmergeStrategy: "rebase" (plugin default)
#   message: "chore(release): Preparations for next release [skip ci]"
set -euo pipefail

if [ "${GITHUB_REF_NAME:-}" != "main" ]; then
  echo "backmerge: release is from '${GITHUB_REF_NAME:-unknown}', not 'main'; skipping."
  exit 0
fi

git config user.name "github-actions[bot]"
git config user.email "41898282+github-actions[bot]@users.noreply.github.com"

if [ -n "$(git status --porcelain)" ]; then
  echo "backmerge: stashing uncommitted workspace changes."
  git stash push --include-untracked --quiet
fi

echo "backmerge: fetching origin."
git fetch origin --prune

echo "backmerge: checking out dev from origin/dev."
git checkout -B dev origin/dev

echo "backmerge: rebasing dev onto origin/main."
git rebase origin/main

echo "backmerge: pushing dev."
git push origin HEAD:dev
