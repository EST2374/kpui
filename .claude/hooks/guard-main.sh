#!/usr/bin/env bash
# PreToolUse hook for Bash: keeps work off `main`, so every change goes through a feature branch
# and a pull request. It blocks
#   - `git commit` and `git push` while `main` is checked out, and
#   - `git push ... main` from any branch.
# Exit code 2 rejects the tool call and shows the message to the agent.
#
# Only lines that start a git command are inspected; text that merely mentions these commands
# (a heredoc writing documentation, a commit message) passes.
set -euo pipefail

branch=$(git -C "${CLAUDE_PROJECT_DIR:-.}" symbolic-ref --quiet --short HEAD 2>/dev/null || true)

BRANCH="$branch" python3 -c '
import json, os, re, sys

try:
    command = json.load(sys.stdin).get("tool_input", {}).get("command", "")
except Exception:
    sys.exit(0)

# A git invocation at the start of a line or right after a shell separator.
START = r"(?:^|[;&|(]\s*|&&\s*|\|\|\s*)\s*git\s+(?:-C\s+\S+\s+)?"
commits = re.search(START + r"commit\b", command, re.M)
pushes = [m.group(1) for m in re.finditer(START + r"push\b([^\n;&|]*)", command, re.M)]

if os.environ.get("BRANCH") == "main" and (commits or pushes):
    print("kpui: do not commit or push on main. Create a feature branch first: "
          "git switch -c feat/<name>", file=sys.stderr)
    sys.exit(2)

for arguments in pushes:
    if re.search(r"(?:\s|:)main(?:\s|$)", arguments):
        print("kpui: do not push to main directly. Push the feature branch and open a "
              "pull request.", file=sys.stderr)
        sys.exit(2)
'
