# Agent rules for Duress Alarm

These rules apply to every agent working on this repository. They follow the workflow already established for PlateWatch.

## The workflow (owner, 31 Dec 2026: same as PlateWatch)

Do not skip or reorder steps.

1. **Branch and PR.** Work on a branch and open a PR to `main`. Never push to `main` directly.
2. **Commit and push often.** Commit after every finished step and push straight away. Sessions run in temporary containers, so work that is not pushed can be lost. Never leave a finished step only on the machine.
3. **Check locally before pushing.** Run the unit tests, lint and build for whatever changed. A bug fix comes with a test that fails without the fix. Unfinished work may be pushed to the working branch if its commit message starts with `WIP:` and says what is missing.
4. **CI and Codex review, then merge** (see below). Fix every Codex finding first, including P2 and optional ones. Merging comes only on the owner's request.
5. **Version bump.** The last PR before a release carries a `Version x.y.z` commit.
6. **Deploy the server before tagging.** Never tag a client release before its server is live.
7. **Tag `v<version>`** on the deployed `main` commit. The owner pushes the tag.

Stop and report if any step fails.

## Before merging a pull request

All of these must be true for the **current head commit**:

1. Every CI check has passed.
2. Codex has finished reviewing that commit and has no unresolved findings. A draft PR gets no Codex review: mark it ready first.
3. There are no open review threads or merge conflicts.

Any push restarts CI and the review, so check both again.

## Handoff

`docs/plans/HANDOFF.md` says where the work stands. Update it in the same push whenever a task finishes or a decision is made, so a new session can continue from GitHub alone. `docs/plans/NEXT-SESSION-PROMPT.md` holds the first message to paste. Where they differ from `git log` or GitHub, trust `git log` and GitHub.

## Never commit

- Officer names, numbers, accounts or phone details.
- Locations, including in test data, logs and screenshots. The one exception (owner, 1 Jan 2027): tests may use invented points in the open ocean near 0, 0, never a real place.
- Signing keys, passwords or API keys.

This repository is public.
