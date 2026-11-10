#!/usr/bin/env bash
# Self-test for guard-main.sh. Run it from a feature branch: .claude/hooks/test-guard-main.sh
set -uo pipefail

cd "$(dirname "$0")/../.."
failures=0

check() {
  local expected=$1 description=$2 command=$3
  python3 -c 'import json, sys; print(json.dumps({"tool_input": {"command": sys.argv[1]}}))' "$command" |
    CLAUDE_PROJECT_DIR=$PWD .claude/hooks/guard-main.sh 2>/dev/null
  local actual=$?
  if [ "$actual" = "$expected" ]; then
    echo "ok    $description"
  else
    echo "FAIL  $description (expected $expected, got $actual)"
    failures=$((failures + 1))
  fi
}

check 0 "commit on a feature branch" 'git commit -m "feat: x"'
check 0 "push a feature branch" 'git push -u origin feat/x'
check 2 "push to main" 'cd repo && git push origin main'
check 2 "push HEAD:main" 'git push origin HEAD:main'
check 0 "branch name that only contains main" 'git push origin feat/maintenance'
check 0 "documentation that mentions the command" $'cat > notes.md <<EOF\n5. run `git push origin main`\nEOF'
check 0 "unrelated command" 'ls -la'

exit "$failures"
