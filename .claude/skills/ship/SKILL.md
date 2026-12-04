---
name: ship
description: Get finished work in the kpui repo ready for the maintainer to publish - feature branch, verification, clean local commits, and the exact commands for them to push and open the pull request. Use when the user asks to commit, ship or prepare a PR.
---

# Prepare a change for the maintainer

The maintainer publishes everything themselves. You stop at local commits: never run
`git push`, `gh pr create` or `gh pr merge` (a hook and the permission rules block them).

1. `git status -sb`. If the current branch is `main`, create a branch first:
   `git switch -c <type>/<short-name>` with type `feat`, `fix`, `chore`, `docs`, `refactor` or
   `test`.
2. Run the `verify` skill. Do not continue with failing tests or broken screenshots.
3. Review `git diff` yourself: no debug output, no stray files, docs updated (README,
   `docs/ARCHITECTURE.md`, `AGENTS.md` when commands or conventions changed; the roadmap's
   checkbox when an item lands; `CHANGELOG.md` and the `api/` dumps when public API changed).
4. Commit locally with a Conventional Commit subject (`feat(components): add tabs`) and a body
   that says why. One concern per commit. No `Co-Authored-By` trailer and no "generated with"
   line: commits carry the maintainer's identity only.
5. Write the pull request text (what changed, why, how it was verified, what was not checked)
   to a file outside the repository, without tool attribution.
6. Hand over: list the commits, then give the commands to run, each in its own block, e.g.
   `git push -u origin <branch>` and `gh pr create --base main --title "..." --body-file <file>`.
