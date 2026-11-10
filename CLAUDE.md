@AGENTS.md

## Claude Code specifics

- Project skills live in `.claude/skills/`: `/verify` (tests, screenshots, Android check),
  `/new-component` (checklist for adding a component), `/ship` (branch, commit, push, PR).
- `.claude/agents/kpui-reviewer.md` is a review subagent that knows this project's rules; use it
  when asked to review a branch.
- A `PreToolUse` hook (`.claude/hooks/guard-main.sh`) rejects `git commit` and `git push` on
  `main`. If it fires, create a feature branch instead of working around it.
- When a change affects rendering, read the generated PNGs with the Read tool before claiming
  it works.
