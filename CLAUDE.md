@AGENTS.md

## Claude Code specifics

- Project skills live in `.claude/skills/`: `/verify` (tests, screenshots, Android check),
  `/new-component` (checklist for adding a component), `/native-check` (Kotlin/Native
  tests, pictures and frame costs), `/android-device-check` (emulator or phone, without losing app data), `/ship` (branch, local commits, and the
  push/PR commands for the maintainer).
- `.claude/agents/kpui-reviewer.md` is a review subagent that knows this project's rules; use it
  when asked to review a branch.
- A `PreToolUse` hook (`.claude/hooks/guard-main.sh`) rejects `git commit` on `main` and every
  `git push`, `gh pr create` and `gh pr merge`. Do not work around it: branch, commit locally,
  and let the maintainer publish. It inspects the start of each command line, so write files
  that quote such commands with the Write tool rather than a shell heredoc.
- `.claude/settings.json` turns commit and PR attribution off; do not add it by hand either.
- When a change affects rendering, read the generated PNGs with the Read tool before claiming
  it works.
