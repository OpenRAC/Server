#!/usr/bin/env bash
# Take a name away, see docs/player-keys.md: ACCOUNT CURRENT_NAME PUBLIC_REASON
set -euo pipefail
exec "$(dirname "${BASH_SOURCE[0]}")/run_tool.sh" RemoveName "$@"
