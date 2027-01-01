# Field officer duress alarm: design

Status: approved by the owner on 2026-12-31. Items marked **(my call)** were chosen by the
author and accepted with the design.

## Why

An officer in trouble needs to summon colleagues from any screen, without
drawing attention, and know who is coming and when. Colleagues need to notice
the alarm immediately and reach the officer by the fastest route. Nobody should
be tracked at any other time.

## Goals

- Raise an alarm in under two seconds from almost any screen.
- Make it very hard for a signed-on colleague to miss an alarm.
- Show live positions, routes and arrival times only while an alarm is active.
- Delete all location data when the alarm ends.
- Install on a Samsung S26 Ultra (Android 17) and update itself over the air.
- Work fully as a product by itself, and optionally as part of the CivicMAPS
  suite (owner, 31/12/2026).

## Not in this version

- Replacing radios or emergency calls. Alerts need a data signal at both ends.
- iPhone, tablets, or phones older than Android 16.
- Installing inside Secure Folder or a work profile.
- Voice, video, chat, or spoken turn-by-turn directions.

## What would make this a failure

- An alarm that looks sent but was not.
- A siren that gives away the officer in trouble.
- A phone that silently stops being able to receive alarms.
- Any location kept after an alarm, or collected outside one.
- One client's officers seeing or receiving another client's alarms.
- An alarm that waits for, or depends on, another CivicMAPS product.

## Who uses it

- **Officer:** can raise, receive and respond to alarms.
- **Administrator (my call):** uses a small web page to create and disable
  accounts, see which phones are ready, and close an abandoned alarm.
  There is no self-registration.
- **Control room (owner, 01/01/2027):** sees the live map of active alarms on that
  web page, and can close an alarm. Nothing else, and never a position without
  an active alarm. Built after the phone's own map.

## On its own, or with PlateWatch

**Owner, 31/12/2026:** every primary feature works without any other CivicMAPS
product. Linking is an option, controlled by a switch. This lets each product be
licensed alone or as a suite.

**On its own (the default).** The app has its own accounts, administrator page,
server, database and updates. It never needs PlateWatch to be installed.

**Clients are kept apart (my call).** Each client organisation has its own
officers, administrators, alarms and settings from the first version, because
adding this later would mean rebuilding. As in PlateWatch, each client has its
own database schema. An alarm never leaves its client.

**Link to PlateWatch (my call on the details).** Each client's administrator has
one switch, **off** by default. CivicMAPS makes it available only to clients
licensed for both products. It needs an officer number that matches in both.

| With the link on | What happens |
|---|---|
| Officer raises Code 1 in PlateWatch | The same alarm is raised here |
| Officer raises an alarm here | A Code 1 appears for PlateWatch dispatch |
| Officer cancels, or dispatch or an administrator closes it, in either | Both close |
| Soft Code 1 (an unanswered hot-list pop-up) | Not passed on until it becomes a Code 1 |

- The two servers talk to each other, not the two phone apps. Both use one alarm
  ID, so an alarm is never doubled or sent round in a loop.
- Each app raises its own alarm first and passes it on afterwards. If the link is
  down, that alarm still works, the server keeps retrying, and administrators see
  a warning.
- PlateWatch dispatch sees the officer's newest position while the alarm is active
  (owner, 1/1/2027). PlateWatch keeps no trail of it and deletes it at the end.
- PlateWatch asks for the phone's unlock before an officer cancels a Code 1, as
  this app does (owner, 1/1/2027).
- Turning the link off during an alarm takes effect once that alarm ends.

**Carried over from the CivicMAPS rebuild.** The owner decided these for that
project in October and November 2026, and confirmed them for this app on 31/12/2026:

| Earlier decision | What it means here |
|---|---|
| CivicMAPS sets what a client is licensed for; the client's administrator switches features on or off within that | Two levels of control, from the first version |
| Code 1 always works, even while a client's service is under review | A licence problem never stops an alarm being raised, received or cancelled. It can only stop new accounts and optional extras |
| Every client has its own separate staff accounts, even for the same person | No account, session or permission is shared between clients |
| Client single sign-on preferred, otherwise CivicMAPS sign-in with a second factor | Our own sign-in first, with a second factor for administrators. Single sign-on is added when a client needs it |
| Two named administrators per client, plus a separate recovery contact | The administrator page asks for the second administrator during setup |
| Records follow each client's retention schedule, and a person approves each disposal | Alarm records are not deleted automatically. This does not apply to locations, which are always deleted when the alarm ends |
| Aim for a separate environment per client, once cost is assessed | Start with a schema per client on shared servers, built so that a client can be moved to its own. Price both before deployment |

**Volume-down x3 clash.** PlateWatch uses the same presses for Code 1 while it is
on screen, so one press sequence may set off both apps. Linked, they must become
one alarm even though each phone app starts its own. Not linked, both alarms may
be raised. Test this with both apps installed before the pilot.

## Screens and design system

The app and administrator page follow the CivicMAPS Design System (owner,
31/12/2026). Every screen is drawn in `docs/design/index.html`, approved by the
owner on 31/12/2026. The colours, type and icons it uses are in the same folder.

- Red is used only for a live alarm and the SOS button. Problems are amber.
- The alarm banner uses the CivicMAPS Code 1 design: 76 px high on a phone,
  changing between two reds every 900 ms, and solid red when the phone is set to
  reduce motion.
- The officer in trouble never sees a red or flashing screen.

## Signing on

- Officers sign on with an account an administrator created. It holds their
  last name and officer number.
- They enter their organisation's code, which the phone remembers, then their
  email or officer number, and a password (my call).
- One phone per officer. Signing on with another phone signs the first one off,
  and the first phone says so (my call).
- One role per account (my call).
- **Signed on means active (confirmed by the owner).** Only signed-on phones show the SOS
  button and receive alarms. Officers sign off at the end of a shift.
- Sign-on survives a restart once the phone has been unlocked. After 12 hours
  the app reminds the officer that they are still signed on; it never signs
  them off by itself (my call).
- An officer cannot sign off during their own alarm.

## Guided setup and readiness

First sign-on walks through each permission, explains why it is needed, and
checks it. The home screen then shows **Ready** or **Not ready**, with the fix.
The app rechecks when opened and regularly in the background, notifies the
officer if something is switched off, and shows the status to administrators.

| Needed for | Android permission or setting |
|---|---|
| Floating button, flashing banner | Appear on top |
| Volume-down x3 | None: a media session receives the keys |
| Position during an alarm | Precise location, "Allow all the time" |
| Alerts and full-screen alarm | Notifications, full-screen notifications |
| Siren while in the background | Exact alarms. Do Not Disturb must allow alarms, and its access permission lets the app check |
| Staying alive | Unrestricted battery use, Samsung "never sleeping" list |
| Updates | Install unknown apps, for this app |

Android may require "Allow restricted settings" before a directly installed app
can use some of these. Setup must cover that step.

"Allow all the time" location is needed because an alarm can start while another
app is open. The app still reads location only during an alarm.

## Raising an alarm

1. **Floating SOS button:** press and hold for one second (my call). It can be
   dragged to any edge. A tap does nothing except show "Hold for SOS". A thumb
   rolling inside the button still counts as a hold (phone trial).
2. **Volume-down x3:** three separate presses within 1.5 seconds. Holding the
   key does not count. Volume still changes normally. It may not work while
   another app plays media, in a call or in the camera; the trial measures this.

There is no countdown. Quick volume presses are common, so false alarms are
likely; the timing will be tuned during the pilot.

The alarm is sent immediately and never waits for a location fix. If there is no
fix yet, colleagues see "Locating" and the pin appears as soon as one exists.
First fixes can be hundreds of metres out (phone trial), so the pin shows its
accuracy circle and keeps improving.

### On the officer's own phone

It stays silent, with no siren or flashing:

- Two short pulses: alarm received by the server.
- One long buzz, repeated: not sent yet, still retrying. The app never shows
  "sent" until the server confirms it.
- Strong single pulse and a pop-up for each responder: "SMITH 4821 responding,
  6 min".
- Opening the app shows each responder's live pin, name, number and ETA.

A second trigger during an active alarm does nothing.

### Cancelling

Only the activating officer can cancel, by choosing **Threat resolved**,
**False alarm** or **Activated in error**. The phone asks for fingerprint or
screen lock first, so someone who grabs it cannot cancel (my call).
Administrators can close an alarm if the officer's phone is lost or destroyed;
this is recorded as "Closed by administrator" (my call).

## Receiving an alarm

Every other signed-on phone gets, at once:

- a siren at full alarm volume, even in silent mode, and in Do Not Disturb while
  it allows alarms. Android 15 and later do not let an app override Do Not
  Disturb, so a phone set to block alarms shows **Not ready** (corrected 01/01/2027);
- repeating burst vibration;
- a flashing red banner over any app, or full screen if locked. It flashes at
  no more than 2 Hz to avoid triggering seizures (my call).

These continue until the officer taps **Acknowledge** or the alarm ends. The
original volume is then restored. If a phone was offline and reconnects during
an active alarm, it alarms then.

Opening the alarm shows a Google map with:

- the officer's live pin, tagged with last name and number;
- how old the position is, for example "8 s ago", turning amber after 30 s;
- the **Acknowledge** button.

Acknowledging means "I am responding" (my call). After it:

- siren, vibration and flashing stop on that phone only;
- the live pin and tag stay, with the fastest route and ETA;
- the responder's position is shared with the activating officer;
- responders' phones show a quiet notice for each additional responder.

The app can go to the background; an ongoing notification leads back to the map.
When the alarm ends, everyone sees who ended it and why, and the map clears.
Several alarms can be active at once, listed newest first (my call).

## Location and records

- No location is read, sent or shown without an active alarm.
- During an alarm the server keeps only the **latest** position per person, each
  overwriting the last. No trail ever exists.
- Only the activating officer sees responders' positions. All signed-on
  officers see the activating officer's. The control room role sees both
  (owner, 01/01/2027); administrators see neither.
- When an alarm ends the server deletes its positions, routes and ETAs, and
  phones clear theirs. A scheduled sweep catches anything missed.
- Coordinates must never appear in logs, crash reports, push messages or
  backups.
- Kept: who raised it, start and end times, reason, who acknowledged and when,
  for as long as the client's retention schedule says.
- Google receives coordinates to calculate routes, under its own terms.

## Approaches considered

**Where it is installed**

| Option | Trade-off |
|---|---|
| **Personal profile: chosen** | All features work and alarms arrive while work apps are paused. Permissions need guided setup. |
| Work profile | Central updates, but the volume trigger is reported not to work, and nothing arrives while the profile is paused. |
| Fully managed phones | Most control, but removes the personal profile and requires re-enrolment. |

The owner's other app, PlateWatch, already installs and updates in the personal
profile and Secure Folder, so installation is treated as settled. Background
alerts, the volume trigger and the siren still need proving for this app.

**How it is built (my call)**

| Option | Trade-off |
|---|---|
| **Native Android (Kotlin, Compose): chosen** | Direct control of the overlay, volume keys, siren and background services, where the risk lies. |
| Cross-platform (Expo, Flutter) | Eases a later iPhone version, but every critical part would be native code anyway. |

**What runs behind it (owner, 31/12/2026: AWS like PlateWatch, if suitable)**

| Option | Trade-off |
|---|---|
| **AWS, same building blocks as PlateWatch: chosen** | Known setup, deploy process and signing, hosted in Sydney. We build the live connection ourselves. |
| Google Firebase | Live data built in, but a second platform to run, secure and pay for. |

PlateWatch's setup is suitable with these changes, because a missed alarm costs more than a missed plate:

| PlateWatch today | Duress alarm |
|---|---|
| One server copy | Two at all times, in separate data centres |
| Standby database optional, off by default | Standby database always on |
| No push alerts | Google push (FCM), the standard way to wake a sleeping Android phone |
| Shared by one app | Its own stack, database and keys, so work on either app cannot stop the other |

This is the live setup. The test version runs one server and no standby, to save cost (owner, 31/12/2026).

## How it fits together

- **App:** `minSdk` 36, `targetSdk` 37. Trigger detection, alarm state,
  alerting, location sharing, map, readiness and updating are separate units,
  so the logic is testable without a phone.
- **Server:** Node.js and PostgreSQL on ECS Fargate behind a load balancer, in
  `ap-southeast-2`, defined with CDK as in PlateWatch.
- **Accounts:** held by our server, with hashed passwords and revocable
  sessions. Administrators have a separate role, within their own client only.
- **Alarm state:** only the server changes it. Raise, acknowledge, cancel, send
  push, calculate ETAs, delete locations and manage accounts. Raise carries an
  ID made by the phone so retries cannot create duplicates. The server matches it
  only against that officer's own alarms. A bad or reused ID never causes a
  refusal: the alarm is raised under a new one (a PlateWatch lesson). The server confirms
  an alarm only once it is saved.
- **Live connection:** a WebSocket from each signed-on phone. PostgreSQL
  `LISTEN/NOTIFY` carries changes between the two server copies.
- **Live positions:** one row per person in an unlogged table, overwritten each
  time and deleted when the alarm ends. PostgreSQL empties unlogged tables when
  a backup is restored, so old positions cannot come back. The server plan must
  prove this on a restored copy.
- **Push:** a Firebase project used only for FCM, as a wake-up signal. The
  message says only "check in". It holds no name, number, client, alarm ID or
  location, and the phone then asks our own server over its signed-in
  connection. Google therefore holds an app installation ID, which only our
  server can match to an officer, and can see when a phone was woken. FCM may
  process this outside Australia, so it goes in each client's privacy
  assessment. No Firebase sign-in, analytics, crash reports or database.
  Separate projects for test and live. The server uses short-lived access from
  its AWS role, with no stored Google key (to be proven in the push plan).
  Alarms still work with push switched off or Google unavailable (rules set
  01/01/2027).
- **Google Maps SDK** draws the map. The **Routes API** is called only from the
  server, so its key is never in the app. ETAs refresh at most every 30 seconds
  per responder to limit cost.
- **Administrator page:** served by the same server.

Positions update about every 3 seconds during an alarm.

### Two delivery paths

A high-priority push message can be delayed or downgraded. While signed on, the
app therefore also keeps a live database connection in a foreground service.
A push message only wakes the phone to fetch the alarm from our server; the
alarm ID prevents doubles.

### Android 17 rules that must be met

- **Siren:** apps targeting Android 17 have background audio silenced *without
  an error* unless a suitable foreground service is running. Services started by
  a push message do not normally qualify. The exemption is to hold exact-alarm
  permission and play with `USAGE_ALARM`, with a foreground service running.
  Both are mandatory. Test with
  `adb shell cmd audio set-enable-hardening` and check for `AudioHardening` log
  entries.
- **Location:** a location service started in the background fails unless
  background location is granted.
- **Volume trigger:** Play Protect blocks installing an app from a file if it
  declares accessibility access, so the trigger uses a media session instead.
- **Developer verification:** Google expands this worldwide in 2027. The app
  must be registered to a verified developer before the pilot.

## Over-the-air updates

1. A version tag in GitHub builds, tests and signs the APK.
2. The APK, named by its checksum, then the version file go to a private S3
   bucket. The server passes them only to signed-on officers.
3. The app checks at sign-on and every six hours, verifies the checksum, and
   installs. It never installs during an active alarm.
4. Android permits an app to update itself without a tap when conditions are
   met, once every 30 seconds. If Android asks anyway, the officer gets a
   one-tap prompt. Only one request runs at a time.
5. An update can force-stop the app and lose Android's update message. The app
   remembers that the officer is signed on, and restores its service from exact
   alarms and whenever it is opened. The server flags a phone that goes quiet.

An administrator can set a minimum version; older phones show **Not ready**.
The signing key is new for this app and lives in AWS Secrets Manager, read by
GitHub through a short-lived role as in PlateWatch, with an offline backup.
**Losing it means every phone must be reinstalled by hand.** It must never be
committed.

## Testing

- Automated: trigger timing, alarm states, retries, duplicates, cancellation,
  deletion of locations, security rules, and update checks.
- On real S26 Ultras: siren, vibration, overlay, volume keys, locked and
  screen-off behaviour, overnight idle, restart, and updating. The development
  environment has no phone emulator.
- A separate test copy of the app and server, clearly labelled, keeps drills
  away from live alarms.

## Build order

1. **Phone trial (throwaway):** proves the floating button, volume-down x3 with
   the screen on, locked and off, the background siren, and self-update on one
   S26 Ultra. If the volume trigger fails with the screen off, that limit is
   documented and alternatives are discussed before continuing.
2. Sign-on, administrator page, guided setup and readiness.
3. Raise, receive, acknowledge and cancel.
4. Live map, routes, ETAs and location deletion.
5. Over-the-air updates and release signing.
6. Optional PlateWatch link. It also needs changes in PlateWatch.
7. Pilot with a small group, then tune trigger timing.

## Needed from the owner

- Access to deploy a separate stack in the PlateWatch AWS account.
- A free Firebase project, used only for push alerts.
- A Google Maps key for this app; the existing billing account can be used.
- At least two S26 Ultras for testing.
- Confirmation that policy allows the app's location permission in the personal
  profile.

Developer verification for directly installed apps is due to expand globally in
2027. The owner should register as a verified developer before rollout.
