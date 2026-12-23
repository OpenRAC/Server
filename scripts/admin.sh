#!/usr/bin/env bash
# List staff or appoint the first owner, see docs/admin.md: grant ACCOUNT owner, or list
set -euo pipefail
exec "$(dirname "${BASH_SOURCE[0]}")/run_tool.sh" AdminCli "$@"
