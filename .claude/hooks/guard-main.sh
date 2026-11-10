#!/usr/bin/env bash
# PreToolUse hook for Bash. It enforces the two rules agents work under in this repository:
#   - nothing is committed while `main` is checked out (work happens on feature branches), and
#   - agents never publish: `git push`, `gh pr create` and `gh pr merge` are the maintainer's.
# Exit code 2 rejects the tool call and shows the message to the agent.
#
# Only lines that start a command are inspected; text that merely mentions these commands
# (a heredoc writing documentation, a commit message) passes. The hook runs for agent sessions
# only, so it never gets in the way of the maintainer's own terminal.
set -euo pipefail

branch=$(git -C "${CLAUDE_PROJECT_DIR:-.}" symbolic-ref --quiet --short HEAD 2>/dev/null || true)

BRANCH="$branch" python3 -c '
import json, os, re, sys

try:
    command = json.load(sys.stdin).get("tool_input", {}).get("command", "")
except Exception:
    sys.exit(0)

# A command at the start of a line or right after a shell separator.
START = r"(?:^|[;&|(]\s*|&&\s*|\|\|\s*)\s*"
GIT = START + r"git\s+(?:-C\s+\S+\s+)?"

if re.search(GIT + r"push\b", command, re.M) or re.search(START + r"gh\s+pr\s+(?:create|merge)\b", command, re.M):
    print("kpui: agents do not push, open pull requests or merge here; the maintainer does. "
          "Commit locally, then tell them the command to run.", file=sys.stderr)
    sys.exit(2)

if os.environ.get("BRANCH") == "main" and re.search(GIT + r"commit\b", command, re.M):
    print("kpui: do not commit on main. Create a feature branch first: "
          "git switch -c feat/<name>", file=sys.stderr)
    sys.exit(2)
'
