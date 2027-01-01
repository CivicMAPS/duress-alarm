# Location and Maps Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** During an alarm, colleagues see where the officer is and how to reach them, the officer sees who is coming and when, and every position is gone when the alarm ends.

**Architecture:** Phones send their position over the live connection only while they have a part in an active alarm. The server keeps one row per person, overwritten each time, and deletes it as soon as the alarm has ended. Positions travel in a message of their own, so nothing about them can delay, block or lose an alarm. The map and routes sit behind two small interfaces, so their supplier can change without touching the rest.

**Tech Stack:** As in `2027-01-01-alarms.md`. Positions use Android's own `LocationManager`. Part B adds `com.google.maps.android:maps-compose:10.1.0` and Google's Routes API, called with Node's own `fetch`.

**Spec:** `docs/superpowers/specs/2026-12-31-duress-alarm-design.md` (Receiving an alarm; Location and records). **Screens:** `docs/design/index.html` (C5, C6, D3 to D6). **Evidence:** location rows in `docs/trial/results.md`.

## Two parts

- **Part A, Tasks 1 to 4:** positions, straight-line distance and age. Needs no map supplier, key or cost, and is useful by itself.
- **Part B, Tasks 5 and 6:** the map, routes and arrival times. The supplier is Google (see "Supplier" below).

Task 7 proves whatever has been built. Part A can be released before Part B.

## Global Constraints

Those of the alarms plan still apply, except its "No location" line. In addition:

- No position is read, sent or stored without an active alarm.
- Raising, acknowledging and cancelling never wait for a position, a map or a route, and work with all three unavailable.
- The server keeps only the latest position per person, in an unlogged table. No trail, in any table, log or file.
- Only the officer who raised an alarm sees responders' positions. Every signed-on officer sees the raising officer's. Administrators see none. From Part C, accounts with the Control room role see both, for active alarms of their own client only.
- Coordinates never appear in logs, errors, database notices, push messages, files on the phone, or test data of real places. Tests use points in the open ocean near 0, 0.
- Age is counted from how old a fix was when sent, never by comparing two phones' clocks.
- A position older than 30 seconds turns amber and keeps its last pin.
- Keys are never in the repository or its logs.

## Review Focus

1. An alarm ends while a position is on its way: it must not be stored after the deletion (Task 1).
2. The first fix is hundreds of metres out and a better one follows, or a worse one follows a good one (Task 3).
3. A phone loses signal: its last position stays and ages, and the newest one is sent on reconnecting, not a backlog (Tasks 2 and 3).
4. An officer responds to two alarms, and one ends: sharing continues for the other only (Tasks 1 and 3).
5. Location is switched off or refused mid-alarm: the alarm carries on and colleagues are told there is no position (Tasks 3 and 4).

## Decisions made in this plan

- **Who shares:** the officer who raised the alarm, from the moment of raising; each responder, from the moment the server confirms their acknowledgement. Both stop when their last active alarm ends.
- **How often:** every 3 seconds, even when standing still, so that the age stays true.
- **Which fix:** the newest, unless it is at least twice as inaccurate as one under 10 seconds old.
- **"Open in Google Maps"** (screen D4) hands the officer's position to the responder's own Google Maps for directions while driving. It belongs in Part A because it needs no key. Google Maps may keep that destination in the responder's own history, which this app cannot delete. This goes in the privacy assessment.
- **The button shows only after acknowledging,** so a position never leaves the app for someone who is not responding.
- **Arrival times** are for driving, in current traffic. Within 1 km the walking time is also asked for, and the faster one is shown.

## Supplier

Checked on 1/1/2027. The design chose Google Maps. Two points were not known then:

| | Google Maps | Amazon Location | Open map we run ourselves |
|---|---|---|---|
| Terms | No use for "High Risk Activities", where failure "would reasonably be expected to result in death, serious personal injury" | No use with "critical systems that may lead to serious bodily injury or death" (82.7) | No such rule in the OpenStreetMap licence. Credit required |
| Who receives positions | Google | Amazon and its map supplier, possibly outside Australia | Nobody else |
| Live traffic | Yes | Yes | No, so arrival times are rougher |
| Cost | Map in the app is free. Routes with traffic: 5,000 a month free, then US$10 per 1,000 | Per map tile and route | No fee per use, but another part to run and map data to refresh |

Whether a duress alarm falls under the first row is for Google, or the owner's legal adviser, to answer in writing. **Answered on 1/1/2027:** the owner's legal team confirmed with Google that Google Maps can be used for a duress alarm. The supplier is Google.

Cost example: 5 responders in a 15-minute alarm make about 150 route requests, so the free amount covers about 33 such alarms a month. After that each costs about US$1.50. Walking requests within 1 km add a little. The free amount is shared with anything else on the same Google billing account.

## Messages

Over the live connection, all added beside the existing ones. Version 0.2.0 ignores them.

| Direction | Message |
|---|---|
| Phone to server | `{ type: 'position', lat, lon, accuracy, age }`, metres and milliseconds |
| Server to phone | `{ type: 'positions', alarms: [{ id, officer, responders, route }] }`, active alarms only |

`officer`: `{ lat, lon, accuracy, age }` or null. `responders`: `[{ number, position, distance, seconds }]`, present only for the officer who raised that alarm. `route`: `{ seconds, metres, line, walk, age }` for this phone's own way there, or null. Since Part B a responder has `route: { seconds, metres, walk }` or null in place of `seconds`, which was always null.

Sent at most once a second to each phone, and once on connecting. An alarm missing from the list has no positions.

## Files

| Path | Responsibility |
|---|---|
| `server/src/migrations/client/003_positions.sql`, `positions.ts` | The table, who may write and see, deletion. No HTTP |
| `server/src/live.ts` | Receiving positions, telling phones |
| `server/src/routes.ts` (Part B) | Asking for a route. The only file that knows the supplier |
| `android/…/location/Fixes.kt` | Which fix to keep. No Android classes |
| `android/…/location/LocationSharing.kt` | Reading location during an alarm, and sending |
| `android/…/location/Positions.kt` | Others' positions in memory, their age and distance |
| `android/…/alarm/AlarmMap.kt` (Part B) | The map. The only file that knows the supplier |

---

## Part A

### Task 1: Positions on the server

**Files:** Create `003_positions.sql`, `positions.ts`; modify `alarms.ts`; test `server/test/positions.test.ts`.

**Interfaces – produces:**

```ts
interface Position { lat: number; lon: number; accuracy: number; age: number }
savePosition(s: OfficerSession, p: Position): Promise<boolean>   // false when this officer has no part in an active alarm
readPositions(c: ClientDb): Promise<AlarmPositions[]>             // one query for all phones of a client
positionsFor(all: AlarmPositions[], accountId: string): PositionsView[]
sweepPositions(c: ClientDb): Promise<number>
```

**Table:** `create unlogged table positions (account_id uuid primary key references accounts (id), lat, lon, accuracy double precision not null, taken_at timestamptz not null)`. `taken_at` is the server's clock minus `age`.

Ending an alarm is committed first. Then the positions of everyone who has no part in another active alarm are deleted, for at most half a second, and a sweep removes whatever that missed. `savePosition` takes no lock on the alarm. It looks again after writing and deletes the position if the alarm has ended. (Changed after the Codex review of PR #10: with the deletion in the same transaction, trouble with positions could stop an alarm from being cancelled.)

- [ ] **Step 1: Write the failing tests:**
  - without an active alarm nothing is stored, for an officer, a colleague who has not acknowledged, and an ended alarm;
  - 20 saves by one officer leave one row;
  - ending by the officer and by an administrator each leaves no row; a responder to a second active alarm keeps theirs;
  - 50 rounds of saving and ending at the same moment always leave no row;
  - the raising officer sees responders; a responder and a bystander see only the officer; another client sees nothing;
  - latitude beyond 90, longitude beyond 180, negative or non-number values, and an age over 10 minutes are refused;
  - a row left behind by hand is removed by `sweepPositions`;
  - `pg_class.relpersistence` is `u` for the table, and no other table in the schema has a coordinate column.
- [ ] **Step 2: Run** `npx vitest run test/positions.test.ts`. Expected: FAIL, no such module.
- [ ] **Step 3: Implement.** **Step 4: Run again, then `npm test`.** Expected: PASS.
- [ ] **Step 5: Commit** "Positions exist only while an alarm is active".

### Task 2: Positions reach the right phones

**Files:** Modify `live.ts`, `main.ts`; test `server/test/positionDelivery.test.ts`, `test/shift.ts`.

**Interfaces – consumes:** Task 1. **Produces:** the messages above. Notices hold `{ kind: 'positions', clientId }` only. Alarm lists and positions have separate queues. The sweep runs every minute.

- [ ] **Step 1: Write the failing tests:**
  - a position sent to one server copy reaches phones on the other, and no phone of another client;
  - 30 positions in a second reach each phone as at most 2 messages, the last one newest;
  - a phone connecting mid-alarm gets positions at once; after the alarm ends it is sent an empty list;
  - a failing positions query does not delay or stop an alarm list;
  - a badly formed position is ignored and the connection stays open, because closing it could cost an alarm;
  - a log captured during all of this holds no coordinate.
- [ ] **Step 2: Extend `shift.ts`:** 100 phones, one alarm, 20 responders sending every 3 seconds. Fails if an alarm raised during that waits more than 2 seconds anywhere.
- [ ] **Step 3: Run.** Expected: FAIL. **Step 4: Implement. Step 5: Run** `npm test && npm run check` and the shift test. Expected: PASS.
- [ ] **Step 6: Commit** "Positions reach only those who may see them".

### Task 3: The phone shares its position

**Files:** Create `Fixes.kt`, `LocationSharing.kt`; modify `LiveService.kt`, `LiveClient.kt`, `AndroidManifest.xml` (`FOREGROUND_SERVICE_LOCATION`, service type `specialUse|location`), `SetupItem.kt`; test `FixesTest.kt`, `LocationSharingTest.kt`, `LiveServiceTest.kt`.

**Interfaces – produces:**

```kotlin
data class Fix(val lat: Double, val lon: Double, val accuracy: Float, val at: Long)  // at: elapsedRealtime
fun better(old: Fix?, new: Fix): Fix
fun sharing(state: DeskState, me: String): Boolean
class LocationSharing(context: Context, send: (Fix) -> Boolean) { val mine: StateFlow<Fix?>; fun set(on: Boolean) }
```

`sharing` is true while `own` is `Sending` or `Active`, or while an active alarm lists this officer as a responder. Location comes from Android's combined source and GPS together, as in the trial. The service takes the `location` type only while sharing.

- [ ] **Step 1: Write the failing tests:**
  - `better`: a newer equal fix wins; a fix twice as inaccurate loses to one 9 seconds old and wins over one 11 seconds old; 300 m then 8 m gives 8 m;
  - every case of `sharing`, including two alarms with one ended, and a cancel being sent;
  - no location request exists before an alarm, after it ends, or after signing off;
  - the alarm is sent when location is refused, switched off, or throws when the service changes type;
  - while offline nothing is queued; on reconnecting only the newest fix is sent, with its true age;
  - a responder starts sharing only after the server confirms the acknowledgement;
  - a restart of the service mid-alarm starts sharing again;
  - no file in the app's storage holds a coordinate.
- [ ] **Step 2: Run** the app's tests. Expected: FAIL. **Step 3: Implement.** The setup step's note becomes: "Location is read only while an alarm is active. Colleagues see it then, and it is deleted when the alarm ends." **Step 4: Run tests, lint and `check-apk.sh`.** Expected: PASS.
- [ ] **Step 5: Commit** "Share position only during an alarm".

### Task 4: Distance and age on the alarm pages

**Files:** Create `Positions.kt`; modify `AlarmScreens.kt`, `AlarmPages.kt`, `Raising.kt`, `DuressApp.kt`; test `PositionsTest.kt`, `AlarmScreensTest.kt`, `RaisingTest.kt`.

Replaces "Location is not built yet in this copy" everywhere. Until Part B the space for the map shows the distance in large type.

- [ ] **Step 1: Write the failing tests:**
  - no fix yet: "Locating", and after 30 seconds "No position yet. Ask by radio.";
  - D3 and D4: distance as "1.9 km away" or "240 m away" in a straight line, accuracy as "Within 48 m", and the age badge; over 30 seconds: amber, "Position is 48 s old", "SMITH may have moved. Still trying to update.";
  - the age keeps counting with no connection;
  - C5 and C6: each responder's distance and age; a responder without a position still shows as responding;
  - this phone's own location off during an alarm: "Location is off. Colleagues cannot see where you are." with "Fix now";
  - "Open in Google Maps" appears only after acknowledging and with a position, and opens driving directions to the newest one; without Google Maps installed any map app is used, and with none the button is hidden;
  - when the alarm ends, every position leaves memory and the screen.
- [ ] **Step 2: Run.** Expected: FAIL. **Step 3: Implement. Step 4: Run, and compare each screen's picture with the design.** Expected: PASS.
- [ ] **Step 5: Commit** "Show how far away and how old a position is".

---

## Part B

### Task 5: Map, D3 to D6 and C6

**Files:** Create `AlarmMap.kt`; modify `build.gradle.kts`, `android.yml`, `AlarmScreens.kt`, `check-apk.sh`; create `android/test-key.sh`; test `AlarmMapTest.kt`, `AlarmScreensTest.kt`.

**Interfaces – produces:** `@Composable fun AlarmMap(pins: List<Pin>, route: List<Point>, modifier: Modifier)`, with a stand-in for tests, because Google's map does not draw without a phone.

The map key is limited to this app's name and signing certificate. Today every test build is signed with a new key, so the map would refuse it. `test-key.sh` runs in the owner's CloudShell and prints one value to paste into the GitHub secret `TEST_SIGNING_KEY`, and the certificate fingerprint Google asks for. From then on a new test build also installs over the old one. This key signs only the test copy. The map key itself is the GitHub secret `MAPS_ANDROID_KEY`.

- [x] **Step 1: Write the failing tests:** pins are red for the officer, green for responders and light gold for "You", as in the approved drawing, on the officer's own phone, with name and number; accuracy circles; the view fits all pins once and then leaves the officer's zoom alone; a screen reader hears who is where; no key, no Google services or no network shows the Part A page; a build without the secrets still succeeds and has no map.
- [x] **Step 2: Run.** Expected: FAIL. **Step 3: Implement. Step 4: Run tests, lint and `check-apk.sh`,** which now also fails if a key is in a build that should have none. Expected: PASS.
- [x] **Step 5: Commit** "Alarm map".

### Task 6: Routes and arrival times

**Files:** Create `routes.ts`; modify `positions.ts`, `live.ts`, `config.ts`, `deploy/aws/lib/stack.ts`, `deploy/aws/README.md`, `AlarmScreens.kt`, `Raising.kt`; test `server/test/routes.test.ts`, `deploy/aws/test`, `AlarmScreensTest.kt`.

**Interfaces – produces:** `type Router = (from: Point, to: Point, walk: boolean) => Promise<Route | null>`.

Request: `POST https://routes.googleapis.com/directions/v2:computeRoutes`, `travelMode` `DRIVE` with `TRAFFIC_AWARE`, or `WALK`; field mask `routes.duration,routes.distanceMeters,routes.polyline.encodedPolyline`; 5-second limit. Each responder's route is asked for at most every 30 seconds, by one server copy. Results are kept in an unlogged table, `routes`, like positions: live has two servers, and each must show the route the other one found. The row also says when it was last asked for, so no advisory lock is needed. Ending the alarm deletes it, and nothing older than 90 seconds is shown. (The plan first said memory only.) The key is a secret in AWS Secrets Manager, limited to the Routes API, with a daily cap set at Google. The owner enters it in the AWS console.

- [x] **Step 1: Write the failing tests:** two server copies make one request per responder per 30 seconds; nothing is asked once the alarm has ended, and an answer that arrives later is dropped; walking is asked for only within 1 km; no key, a refusal, a timeout and an empty answer all leave positions and distances working and log no coordinate; 10 failures in a row pause requests for a minute; C5 says "6 min away", C6 and D4 show minutes and road distance, D6 says "6 min to last position", and without a route the straight-line distance returns.
- [x] **Step 2: Run.** Expected: FAIL. **Step 3: Implement. Step 4: Run every server, AWS and app check.** Expected: PASS.
- [x] **Step 5: Commit** "Routes and arrival times".

---

## Part C: the control room's map

Added by the owner on 1/1/2027, after Part B and in its own PR, with the owner's limit: do not drift from the phone app, and add no workforce features. It is the map of an active alarm on the page that exists already, for one new role. Nothing in the phone app waits for it or depends on it.

### Task 8: Control room role and map

Starts only when the owner has approved the drawn screen, and has made a third Google key for the web page, limited to its address.

**What is built**

- A third role, `control_room`. It signs in like an administrator, second factor included, and opens the Alarms page only: no accounts, phones, settings or records. An administrator creates it on the page that creates the other accounts.
- On each active alarm, a map with the officer, the responders, names and the age of each position, and the distances and arrival times Part B has already worked out. No route is asked for because of this page.
- The Close button that is there today.

**What is not built:** officers' positions without an alarm, patrol or shift views, tracking, history or replay, messages, assigning or dispatching officers, reports, and a "respond" button. Administrators still get no map. Anything further needs the owner's request.

- [ ] **Step 1: Draw the screen** in `docs/design`, and wait for the owner's approval.
- [ ] **Step 2: Write the failing tests:** the control room account gets positions for active alarms of its own client, and none once the alarm has ended; an administrator and another client's control room get none; the role is refused every other administrator request; over 30 seconds a position is amber; without a map key or with Google away the list, distances and Close still work; the page keeps no position after the end; no coordinate reaches a log.
- [ ] **Step 3: Run.** Expected: FAIL. **Step 4: Implement. Step 5: Run every server, page and AWS check.** Expected: PASS.
- [ ] **Step 6: Commit** "Control room map". Then the review, checks and PR steps of Task 7.

### Task 7: Proof

**Files:** Modify `server/test/endToEnd.ts`, `EndToEndTest.kt`, version 0.3.0, READMEs, HANDOFF, the design; create `docs/testing/location.md`.

Run it after Part A, and again after Part B.

- [ ] **Step 1: End to end, with the app's own code and a real server:** one phone raises and moves, the other acknowledges and sees it move; the officer sees the responder; the server restarts mid-alarm and both recover; after the end neither phone nor the database holds a position.
- [ ] **Step 2: Prove the database keeps nothing:** stop PostgreSQL hard during an alarm and start it again: the table is empty and fills within 3 seconds. On AWS, restore a backup taken during a test alarm and show the table is empty. This needs the owner, because the AWS organisation has refused restores before.
- [ ] **Step 3: Write the phone test:** raising outdoors, indoors, locked and in a pocket; walking 200 m; aeroplane mode for 1 minute; location switched off mid-alarm; directions opening in Google Maps. One phone covers raising; the rest needs a second S26 Ultra.
- [ ] **Step 4: Run every check in the README files.** Expected: all pass.
- [ ] **Step 5: One independent review of the whole branch,** then fix what it finds, each with a test that failed first.
- [ ] **Step 6: PR, GitHub checks and Codex.** After the merge the owner starts Deploy, then installs the new version.

## Needed from the owner

- **Settled on 1/1/2027:** policy allows location in the personal profile on phones the organisation owns.
- **For Part B:** two Google keys (one for the app's map, one for routes) and the test signing key. Step-by-step instructions come with Task 5.

## Not in this plan

Spoken or turn-by-turn directions inside the app, and maps without signal: the design leaves them out. Push alerts, app updates and the PlateWatch link have plans of their own.
