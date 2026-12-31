# Handoff

Read this first. Where it differs from `git log` or GitHub, trust those.

## Position

- Design approved by the owner on 31/12/2026: `docs/superpowers/specs/2026-12-31-duress-alarm-design.md`.
- Working on the phone trial: `docs/superpowers/plans/2026-12-31-phone-trial.md`.
- Branch `claude/fervent-faraday-xv0iqv`, PR #1.

## Phone trial progress

| Task | State |
|---|---|
| 1 Project and trigger rules | Done, 10 tests |
| 2 Log and permission checklist | Done |
| 3 Service, SOS button, siren and location | Built; needs a real phone to prove |
| 4 Volume-down x3 | Built; needs a real phone to prove |
| 5 Self-update | Built; needs a real phone to prove |
| 6 Phone test | Round 1 log received: `docs/trial/results.md`. Next: the owner runs `docs/trial/round-2.md` with version 5 |

## Decisions

- Install in the personal profile. Only signed-on users receive alarms.
- PlateWatch uses neither the "appear on top" nor the accessibility permission, so it does not prove those here. That is why the trial comes first.
- The repository stays public (owner, 31/12/2026).
- The server runs on AWS like PlateWatch, as its own stack, with two server copies and a standby database (owner, 31/12/2026: "if suitable"). Firebase is used only for push.
- PlateWatch already has a Code 1 alarm (siren, live pin, location trail). Ask the owner how the two should relate before planning raise and receive.

## Waiting on the owner

- Round 2 results.
- How this app and PlateWatch's Code 1 should relate.
- One S26 Ultra for the trial, and later a second.

## Traps

- Maven Central rate-limits the build containers (HTTP 429). Gradle uses Google's mirror first.
- Builds signed with different keys cannot update each other. Until there is a release key, uninstall the old trial before installing a new build.
- Android allows one silent self-update every 30 seconds. A second request asks for a tap.
- An app in Samsung's Secure Folder may be unable to get accessibility access. Check for the blue folder badge first.
- Only `gh api` (REST) works, not `gh pr`.

## Build the trial

`cd trial && ANDROID_HOME=/opt/android-sdk ./build-trial.sh` writes `trial/build/duress-trial-v5.apk` (raise `FIRST` in the script by two for each new trial). CI attaches the same file to each run.

Tests: `./gradlew testDebugUnitTest lintDebug`. There is no phone emulator in the build container.

## Review of the trial (31/12/2026)

An independent review found eight problems and all were fixed before the app went to the owner. Two matter for the real app:

- A `MediaSession` needs a callback, or Android never passes it volume keys.
- Android 17 can ignore volume changes made before the foreground service starts. Keep the saved volume until the change reads back.
- Without `MODIFY_AUDIO_SETTINGS`, Android will not restore a very low alarm volume (found by Codex).
