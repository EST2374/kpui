---
name: ship
description: Take finished work in the kpui repo from the working tree to an open pull request - feature branch, verification, conventional commit, push, PR. Use when the user asks to commit, push, ship or open a PR.
---

# Ship a change

1. `git status -sb`. If the current branch is `main`, create a branch first:
   `git switch -c <type>/<short-name>` with type `feat`, `fix`, `chore`, `docs`, `refactor` or
   `test`. Never commit on `main` (a hook blocks it).
2. Run the `verify` skill. Do not continue with failing tests or broken screenshots.
3. Review `git diff` yourself: no debug output, no stray files, docs updated (README,
   `docs/ARCHITECTURE.md`, `AGENTS.md` when commands or conventions changed).
4. Commit with a Conventional Commit subject (`feat(components): add tabs`) and a body that says
   why. One concern per commit.
5. Push the branch: `git push -u origin <branch>`.
6. `gh pr create --base main --fill` and complete the template: what changed, why, and exactly
   how it was verified (commands run, screenshots looked at, Android checked or not).
7. Report the PR URL. Do not merge unless asked.
