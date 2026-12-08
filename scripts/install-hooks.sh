#!/usr/bin/env bash
# Point git at the versioned hooks in .githooks/ (run once per clone).
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
chmod +x .githooks/* scripts/*.sh
git config core.hooksPath .githooks
echo "Git hooks installed from .githooks/ (pre-commit: bump + build, post-commit: tag + push + release)."
