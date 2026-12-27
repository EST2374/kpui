---
name: ship
description: Get finished work in the kpui repo ready for the maintainer to merge - feature branch, verification, clean commits, push, and the pull request. Use when the user asks to commit, ship or prepare a PR.
---

# Publish a change for the maintainer to merge

You push feature branches. The maintainer merges, tags and deletes branches (a hook and the
permission rules block those).

1. `git status -sb`. If the current branch is `main`, create a branch first:
   `git switch -c <type>/<short-name>` with type `feat`, `fix`, `chore`, `docs`, `refactor` or
   `test`.
2. Run the `verify` skill. Do not continue with failing tests or broken screenshots.
3. Review `git diff` yourself: no debug output, no stray files, docs updated (README,
   `docs/ARCHITECTURE.md`, `AGENTS.md` when commands or conventions changed; the roadmap's
   checkbox when an item lands; `CHANGELOG.md` and the `api/` dumps when public API changed).
4. Commit with a Conventional Commit subject (`feat(components): add tabs`) and a body that says
   why. One concern per commit. No `Co-Authored-By` trailer and no "generated with" line: author
   and committer are the maintainer (`git log -3 --format='%an <%ae>, %cn <%ce>'`).
5. Write the pull request text (what changed, why, how it was verified, what was not checked)
   to a file outside the repository, without tool attribution.
6. `git fetch origin main`, then `git push -u origin <type>/<name>`.
7. On a computer where the maintainer's own `gh` is signed in, open the pull request:
   `gh pr create --base main --title "..." --body-file <file>`. From a cloud session do not: GitHub
   marks what is opened there with "Claude". Hand over the branch, the title and the text instead.
