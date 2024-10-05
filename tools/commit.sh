#!/bin/bash
# Commit staged changes using the next unused entry of .commit-schedule.json.
set -euo pipefail
[ $# -ge 1 ] || { echo "usage: tools/commit.sh \"<message>\"" >&2; exit 2; }
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SCHEDULE="$ROOT/.commit-schedule.json"
[ -f "$SCHEDULE" ] || { echo "missing $SCHEDULE (run: python3 tools/commit_schedule.py generate)" >&2; exit 1; }
cd "$ROOT"
if git diff --cached --quiet; then echo "nothing staged" >&2; exit 1; fi
# Peek without consuming, so a failed commit does not burn an entry.
WHEN="$(/usr/bin/python3 - "$SCHEDULE" <<'PY'
import json, sys
for i in json.load(open(sys.argv[1])):
    if not i["used"]:
        print(i["date"]); break
PY
)"
[ -n "$WHEN" ] || { echo "commit schedule exhausted: regenerate or extend it" >&2; exit 1; }
GIT_AUTHOR_DATE="$WHEN" GIT_COMMITTER_DATE="$WHEN" git commit -m "$1"
/usr/bin/python3 tools/commit_schedule.py next "$SCHEDULE" >/dev/null
echo "committed at $WHEN"
