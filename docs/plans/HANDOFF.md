# Handoff

Read this first. Where it differs from `git log` or GitHub, trust those.

## Position

- Design approved by the owner on 31/12/2026: `docs/superpowers/specs/2026-12-31-duress-alarm-design.md`.
- Screens: all 36 are drawn in `docs/design/index.html`, approved by the owner on 31/12/2026.
- **Alarms: `docs/superpowers/plans/2027-01-01-alarms.md`, approved by the owner on 1/1/2027. Built and merged (PR #9) on 1/1/2027.** The owner merged it without Codex this once, because Codex had reached its usage limit. Deployed the same day, and the owner has 0.2.0 installed and signed on. Next for the owner: `docs/testing/alarms.md`.
- **Location and maps: `docs/superpowers/plans/2027-01-01-location-and-maps.md`, Part A merged (PR #10) and deployed on 1/1/2027, as version 0.3.0. The owner ran Part 1 (one phone) of `docs/testing/location.md` on the S26 Ultra the same day: every step as expected. Part 2 needs a second phone. Part B, version 0.4.0, is merged (PR #11) and deployed, and the owner has it installed and signed on: Tasks 5 (the map) and 6 (routes and arrival times). The independent review found nothing critical, 4 important and 8 smaller things: 10 fixed, 2 left as they are (below). Next for the owner: the two Google keys, `docs/LINKS.md`.** Google's routes have been tested only with a stand-in: no key exists yet. Each key is optional, and everything in Part A works without them. The map shows only in a test build made with the secret `MAPS_ANDROID_KEY`, which does not exist yet, so Google's own drawing has not been seen on a phone. Part A (positions and distance) first, then Part B (map and arrival times). Tasks 1 to 4 (Part A) are done: the server keeps and shares positions, the phone sends its own during an alarm, and the alarm pages show distance, accuracy and age. Task 7 for Part A: the end-to-end test covers positions, a database killed mid-alarm came back with no positions and the alarm kept, and the phone test is `docs/testing/location.md`. The independent review is done and all it found is fixed. The owner allowed invented open-ocean points in test data (1 Jan 2027, in `AGENTS.md`). Do not roll the server back below this version while 0.3.0 phones are in use. The server must be deployed before a phone with this version is used.
- **Alarms on the administrator page: a red banner on every page and a sound until someone opens the alarm** (owner, 1/1/2027, after seeing that only a small number in the menu changed). Merged (PR #12). Deployed 2/1/2027; the owner has still to hear and see it on the real server. No new app is needed. Steps to check it: part 3 of `docs/testing/alarms.md`.
- **PlateWatch link: `docs/superpowers/plans/2027-01-01-platewatch-link.md`, approved by the owner on 1/1/2027 with both recommendations: dispatch sees only the newest position and only during an alarm, and PlateWatch asks for the unlock before cancelling.** Built and merged on both sides on 1/1/2027: PlateWatch PR #210 and PR #13 here. PlateWatch 1.16.0 is live since 2/1/2027 02:17 UTC, deployed by the agent that works on PlateWatch, who also runs its `duress-link` command when the owner asks. PlateWatch 1.17.0, live since 2/1/2027, fixed that command for data not yet moved to a registered council. Deployed here on 2/1/2027 (Deploy run 11, `bc823a2`, which also carries PR #12's banner and sound); the health check answers and the page has the new switch. PlateWatch is tagged `v1.16.0`. The owner made the key with `deploy/aws/link-platewatch.sh`, linked the test client and tested on 2/1/2027: "It works as expected in all aspects". **Next (owner, 2/1/2027): the link must be removable when a licence ends, and linking and unlinking must work from the CivicMAPS operator console, without the AWS terminal.** The console is CivicMAPS Platform (owner). Contract, agreed by both sides and approved by the owner on 2/1/2027: `docs/contracts/platewatch-link-control.md`. The owner chose: a reminder and a person who presses Unlink, an authenticator code for operators, one operator is enough, and each product stands alone. **The Duress Alarm server part is built in PR #15**, not merged or deployed: `server/src/linkControl.ts`, `server/src/routes/platform.ts`, migration 006, the command `unlink-platewatch`, and the AWS settings (`deploy/aws/README.md`, "Linking from CivicMAPS Platform"). Checked against a stand-in for PlateWatch, not yet against the real one. The PlateWatch agent builds the PlateWatch part and the Platform panel. Still to do: the three real servers together, then going live in the order PlateWatch, Duress Alarm, Platform, each on the owner's word. `set-client --platewatch off` now also turns the client's switch off, so sharing no longer starts by itself when a licence returns. The app here does not change. PlateWatch phones on 1.15.0 get its unlock as a live update, with no new install. A phone with no screen lock cancels with the reason alone in both apps.
- Owner's rule on officer location (1/1/2027): shared only under duress, when the officer approves a request, or for evidence capture that nobody sees live.
- Every link and the steps for the Google accounts: `docs/LINKS.md`.
- Accounts and readiness (`docs/superpowers/plans/2026-12-31-accounts-and-readiness.md`) is built, merged and running on the test server. See the table below.
- Phone trial: `docs/superpowers/plans/2026-12-31-phone-trial.md`. One short round is left.
- PR #1 (trial, design, screens, plan) merged on 31/12/2026. PR #2 (accounts, administrator page, phone readiness) merged the same day. Work continues on the same branch name, `claude/fervent-faraday-xv0iqv`, in a new PR each time.

## Alarms progress

| Task | State |
|---|---|
| 1 Server rules | Done, 14 tests |
| 2 Requests, and telling every phone | Done: 123 server tests. 100 phones told within 30 ms, also while a whole shift signs on |
| 4 Alarm state on the phone | Done. The phone repeats an alarm until the server answers, also after a restart |
| 5 Raising: SOS button and volume down | Done |
| 6 Receiving: siren, banner and locked screen | Done |
| 7 Alarm pages and cancelling | Done. Cancelling asks for the fingerprint or screen lock |
| 3 Administrator's Alarms and Records pages | Done: 127 server tests, 17 page tests |
| 8 Proof | `android/end-to-end.sh` passes with two phones, including a server restart and a server that is away. The phone test is `docs/testing/alarms.md`. Version 0.2.0. The independent review found nothing critical, 8 important and 4 smaller things, all 12 fixed with tests. 217 app tests, 128 server tests. Merged |

## Accounts and readiness progress

| Task | State |
|---|---|
| 1 to 7 Server, accounts, live readiness, CivicMAPS commands and administrator page | Done: 100 server tests, 14 browser tests |
| 8 AWS stack | Done, 19 tests. **The test server has been live since 1/1/2027** at `https://duress.dev.civicmaps.com.au`. The owner deployed it, and its warning email is confirmed. GitHub deploys it when a person starts it (`.github/workflows/deploy.yml`). A month: test about US$75, live about US$117 |
| 9 Android app and design system | Done, 7 tests |
| 10 Sign on and guided setup | Done, 45 tests in all |
| 11 Stay connected, home and settings | Done, 112 app tests in all |
| 12 End-to-end proof | Done: `android/end-to-end.sh` runs the app's own code against a real server, and in CI. The phone test is written (`docs/testing/accounts-and-readiness.md`) and can start |
| Final independent review | Done on `53ae9d2`: nothing critical, 7 important and 8 smaller findings, all 15 fixed with tests. Reconnecting while asleep needs phone test step 15 to prove |
| Codex review | Clean. PR #2 merged on 31/12/2026 |
| Two tests that failed at random on `main` | Fixed in PR #3. Both were faults in the tests, about timing, not in the app or server |

## Phone trial progress

| Task | State |
|---|---|
| 1 Project and trigger rules | Done, 10 tests |
| 2 Log and permission checklist | Done |
| 3 Service, SOS button, siren and location | Built; needs a real phone to prove |
| 4 Volume-down x3 | Built; needs a real phone to prove |
| 5 Self-update | Built; needs a real phone to prove |
| 6 Phone test | Rounds 1 to 6 logged: `docs/trial/results.md`. Enough is proven to start the real app. One short last round: `docs/trial/round-7.md` with version 17 |

## Decisions

- Install in the personal profile. Only signed-on users receive alarms.
- PlateWatch uses neither the "appear on top" nor the accessibility permission, so it does not prove those here. That is why the trial comes first.
- The repository stays public for now and goes private later (owner, 31/12/2026).
- The decisions carried over from the CivicMAPS rebuild are confirmed for this app (owner, 31/12/2026).
- The app follows the CivicMAPS Design System (owner, 31/12/2026).
- The server runs on AWS like PlateWatch, as its own stack, with two server copies and a standby database (owner, 31/12/2026: "if suitable"). Firebase is used only for push, as an empty wake-up signal (rules in the design, confirmed by the owner on 1/1/2027).
- The test version runs without spares. Live keeps two servers and the standby database: lean must not cost uptime, speed or reliability (owner, 31/12/2026).
- Nothing is included, in test or live, unless the intended use or its reliability needs it (owner, 31/12/2026). The reason for each paid part is in `deploy/aws/README.md`.
- Every primary feature works on its own. Linking to PlateWatch's Code 1 is an optional switch, off by default (owner, 31/12/2026), so products can be licensed alone or as a suite. Details in the design under "On its own, or with PlateWatch".
- Clients are kept apart from the first version, one schema per client as in PlateWatch (author's call, told to the owner 31/12/2026).
- No separate help button on the locked red page: two alarms at the same time are very unlikely (owner, 1/1/2027).
- Alarms are rare: a few in years of service, one at a time, two at the very most (owner, 1/1/2027). Put the testing into one alarm always getting through, not into many at once.
- Google Maps may be used for this app: the owner's legal team confirmed it with Google (owner, 1/1/2027). The owner keeps the written answer.
- The web page gets a live map of active alarms, only for a new Control room role, after the phone map (owner, 1/1/2027). The owner's limit: stay on the primary build, add no workforce features. Part C of the location plan lists what is in and out.
- Location is allowed in the personal profile on phones the organisation owns (owner, 1/1/2027). Not on officers' own phones.

## Waiting on the owner

- The rest of the phone test (`docs/testing/accounts-and-readiness.md`). Setup and sign-on passed on the owner's S26 Ultra on 1/1/2027, and the administrator page showed the phone as READY. Nothing reported yet on overnight, restart, lost signal or a second phone.
- For the map: two Google keys and a test signing key. Steps come with Task 5 of the location plan. For push alerts: a free Firebase project.
- Round 7 results: location outdoors, phone restart, Do Not Disturb. None of these holds up planning.
- The test key and registering the test copy with Google: `android/README.md`. The owner has a verified developer account (1/1/2027).
- One S26 Ultra for the trial, and later a second.

## Left as they are in the map (author's call, told to the owner 1/1/2027)

- After a large jump in a position, such as a poor first fix, the arrival time and line follow at the next request, up to 30 seconds later. Asking sooner would cost more for everyone driving.
- "4 s ago" beside an arrival time is the age of the position. The arrival time itself can be up to 30 seconds older, or 90 if Google does not answer.

## Traps

- The administrator page alerts only while it is open and signed in. It signs out after 30 minutes without use, and then it is silent. A browser may slow a background tab to one check a minute. The phones remain what warns people. A Control room screen will need a longer sign-in.
- Playwright's own calls count as clicks, so a page under test may be allowed to sound. The sound tests hold it off themselves.
- The siren and the officer's own pulses share one vibrator, and stopping either stops both. In `LiveService.alarms` the siren goes last.
- On a locked phone with a colleague's siren sounding, neither trigger works: Android hides the SOS button and volume presses are taken as quietening. One tap on "Acknowledge and respond" and 3 seconds later volume down works again. The red page gets no button of its own (see Decisions).
- Since Android 15 an app cannot override Do Not Disturb. READY therefore needs "Alarms" allowed, both in the officer's own rules and in whatever is on right now.
- Install 0.4.0 only after the test server has been deployed from the same `main`. With the 0.3.0 server it works, but shows no arrival times.
- Install 0.3.0 only after the test server has been deployed from the same `main`. An older server drops the connection of a phone that sends a position.
- Install 0.2.0 only after the test server has been deployed from the same `main`. With the older server every alarm stays "Not sent yet".
- A phone's timers stop while it sleeps, but it still answers the server's pings. The server counts an answered ping as hearing from the phone, or every phone would show "Not heard from" overnight.
- A connection that has sent nothing keeps Node from closing, so `app.ts` closes those itself when stopping. It made one page test fail in CI.
- App tests use `OfflineApp`. Before that they reached the live test server, and its "signed out" answer made one fail at random.
- `injectWS` test phones do not answer pings unless `_autoPong` is set.
- The test copy uses the test server (`drillServer` in `android/gradle.properties`). The live copy has no server address until one exists: `-PliveServer=https://…`.
- Maven Central rate-limits the build containers (HTTP 429). Gradle uses Google's mirror first.
- Test builds are release builds, not debug ones, since 1/1/2027. They are signed with the secret `TEST_SIGNING_KEY` once the owner has set it.
- Builds signed with different keys cannot update each other. Until there is a release key, uninstall the old trial before installing a new build.
- A self-update can force-stop the app (4 of 5 self-updates in the personal profile ended with no update message), so neither the sticky service restart nor `MY_PACKAGE_REPLACED` can be relied on. Exact alarms survive it. Opening the app and the alarm-based check both restore the service (each proven on its own).
- Android allows one silent self-update every 30 seconds. A second request asks for a tap.
- Play Protect blocks apps opened from a file if they declare accessibility, notification listener or SMS access. `build-trial.sh` checks for this. Volume-down x3 uses a media session instead.
- Install in the personal profile, not Secure Folder: the blue folder badge shows the difference. A forgotten copy in Secure Folder, signed with another key, makes the install fail with only "App not installed" (owner's phone, 1/1/2027).
- From 2027 Google expands developer verification worldwide: apps installed outside Play must be registered to a verified developer. Do this before the pilot.
- PlateWatch also uses volume-down x3 for Code 1 while on screen (`MainActivity.java`), so both apps may fire together. Untested.
- The AWS organisation has refused restoring a database from a snapshot (PlateWatch, 21/12/2026). The server plan must prove that old positions do not return after a restore, so sort out that permission first.
- Only `gh api` (REST) works, not `gh pr`.

## Check the app

In `android/`, with `ANDROID_HOME` set: `./gradlew testDrillDebugUnitTest lintDrillDebug assembleDrillRelease`, `./check-apk.sh <apk> <id>` and `./end-to-end.sh` (needs PostgreSQL and `npm ci` in `server/`). Pictures of every screen are written to `android/app/build/screens`.

To put the test copy on a phone: GitHub, Actions, Android, the latest run, `duress-test.apk` at the bottom. It needs a GitHub sign-in. Each build is signed with a new key, so uninstall the old copy first.

## Build the trial

`cd trial && ANDROID_HOME=/opt/android-sdk ./build-trial.sh` writes `trial/build/duress-trial-v17.apk` (raise `FIRST` in the script by two for each new trial). CI attaches the same file to each run.

Tests: `./gradlew testDebugUnitTest lintDebug`. There is no phone emulator in the build container.

## Review of the trial (31/12/2026)

An independent review found eight problems and all were fixed before the app went to the owner. Two matter for the real app:

- A `MediaSession` needs a callback, or Android never passes it volume keys.
- Android 17 can ignore volume changes made before the foreground service starts. Keep the saved volume until the change reads back.
- Without `MODIFY_AUDIO_SETTINGS`, Android will not restore a very low alarm volume (found by Codex).
