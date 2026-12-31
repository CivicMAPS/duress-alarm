# Phone Trial Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** One throwaway APK that shows, on a real Samsung S26 Ultra, whether the SOS button, volume-down x3, background siren, background location and self-update work.

**Architecture:** A single-module Android app in `trial/`, with no server. Trigger rules are plain Kotlin classes tested on the JVM. A foreground service, started from the visible app, owns the overlay button, siren and location. Every result goes to an on-screen log the tester can share.

**Tech Stack:** Kotlin 2.5.0, Android Gradle Plugin 9.5.3, Gradle 9.9.4, Compose BOM 2026.12.00, JUnit 4.13.2.

**Spec:** `docs/superpowers/specs/2026-12-31-duress-alarm-design.md`, build order step 1.

## Global Constraints

- `compileSdk` 37.2, `targetSdk` 37, `minSdk` 36. Targeting 37 is essential: it enables the audio rules under test.
- Application ID `com.civicmaps.duress.trial`; label "Duress TRIAL"; every screen says "TRIAL: does not alert anyone".
- Hold SOS for 1000 ms. Volume-down: three separate presses within 1500 ms.
- Volume keys must still change the volume.
- Coordinates are never logged, shown or stored. Log only accuracy and fix time.
- No `INTERNET` permission.
- Repositories: `google()`, then `https://maven-central.storage-download.googleapis.com/maven2`, then `mavenCentral()`, because Maven Central rate-limits the build machine.
- The trial is deleted in the next plan. No production code may depend on it.

## Not covered by this trial

Push delivery, overnight idle and the live connection need the Firebase project. They are tested in the raise-and-receive plan, before any pilot.

## Review Focus

1. **Volume-down held to mute:** key repeats must not raise an alarm (Task 1).
2. **Volume-down, up, down, down:** ordinary adjusting must not raise an alarm (Task 1).
3. **Dragging the SOS button slowly:** moving it for over a second must not raise an alarm (Task 1).
4. **Triggering while the siren is sounding:** must not start a second siren or save full volume as the "original" (Task 3).
5. **App killed while the siren sounds:** the original alarm volume must be restored on next start (Task 3).

## Files

All Kotlin paths are under `trial/app/src/main/java/com/civicmaps/duress/trial/`; tests are under the matching `src/test` path.

| File | Responsibility |
|---|---|
| `TriplePressDetector.kt`, `HoldDetector.kt` | Trigger rules, no Android imports |
| `TrialLog.kt` | In-memory and on-disk event log |
| `VolumeGuard.kt` | Remembers and restores the alarm volume |
| `Siren.kt` | Siren sound and vibration |
| `TrialService.kt` | Foreground service, overlay, banner, location |
| `VolumeKeyService.kt` | Accessibility service for volume keys |
| `ScreenOffVolume.kt` | Experimental second method for screen-off presses |
| `Updater.kt` | Self-update |
| `MainActivity.kt` | Permission checklist, actions and log |

---

### Task 1: Project and trigger rules

**Files:** Create `trial/` Gradle project with wrapper, `.gitignore`, `TriplePressDetector.kt`, `HoldDetector.kt` and tests `TriplePressDetectorTest.kt`, `HoldDetectorTest.kt`.

**Interfaces:** Produces:
- `class TriplePressDetector(windowMs: Long = 1500)` with `fun onDown(timeMs: Long, repeatCount: Int): Boolean` and `fun reset()`
- `class HoldDetector(holdMs: Long = 1000, slopPx: Float)` with `fun onDown(x: Float, y: Float, timeMs: Long)`, `fun onMove(x: Float, y: Float)`, `fun onUp()`, `fun poll(timeMs: Long): Boolean`, `val dragging: Boolean`

- [ ] **Step 1: Create the Gradle project** with the versions above and `.gitignore` entries `build/`, `.gradle/`, `local.properties`, `*.jks`, `*.keystore`, `app/src/main/assets/update.apk`.

- [ ] **Step 2: Write the failing tests**

```kotlin
class TriplePressDetectorTest {
  private val d = TriplePressDetector()
  @Test fun firesOnThirdPressInsideWindow() {
    assertFalse(d.onDown(0, 0)); assertFalse(d.onDown(700, 0)); assertTrue(d.onDown(1500, 0))
  }
  @Test fun ignoresPressesSpreadTooFar() {
    d.onDown(0, 0); d.onDown(700, 0); assertFalse(d.onDown(1501, 0))
  }
  @Test fun slidesWindowAfterAnEarlyPress() {
    d.onDown(0, 0); d.onDown(2000, 0); d.onDown(2500, 0); assertTrue(d.onDown(3000, 0))
  }
  @Test fun ignoresKeyRepeatsWhileHeld() {
    d.onDown(0, 0); for (i in 1..10) assertFalse(d.onDown(i * 50L, i))
  }
  @Test fun volumeUpResets() {
    d.onDown(0, 0); d.reset(); d.onDown(200, 0); assertFalse(d.onDown(400, 0))
  }
  @Test fun fourthPressDoesNotFireAgain() {
    d.onDown(0, 0); d.onDown(100, 0); d.onDown(200, 0); assertFalse(d.onDown(300, 0))
  }
}

class HoldDetectorTest {
  private val h = HoldDetector(slopPx = 20f)
  @Test fun firesOnceAfterOneSecond() {
    h.onDown(0f, 0f, 0)
    assertFalse(h.poll(999)); assertTrue(h.poll(1000)); assertFalse(h.poll(1100))
  }
  @Test fun releaseCancels() { h.onDown(0f, 0f, 0); h.onUp(); assertFalse(h.poll(1000)) }
  @Test fun dragCancels() {
    h.onDown(0f, 0f, 0); h.onMove(21f, 0f); assertTrue(h.dragging); assertFalse(h.poll(1000))
  }
  @Test fun smallShakeStillFires() { h.onDown(0f, 0f, 0); h.onMove(10f, 10f); assertTrue(h.poll(1000)) }
}
```

- [ ] **Step 3: Run** `cd trial && ./gradlew testDebugUnitTest`. Expected: FAIL, unresolved references.
- [ ] **Step 4: Implement both classes.**
- [ ] **Step 5: Run again.** Expected: 10 tests pass.
- [ ] **Step 6: Commit** `Add trial project and trigger rules`.

### Task 2: Log and permission checklist

**Files:** Create `TrialLog.kt`, `MainActivity.kt`, the manifest and `TrialLogTest.kt`.

**Interfaces:** Produces:
- `class TrialLog(file: File, now: () -> Long)` with `fun add(event: String, phone: String)`, `fun lines(): List<String>` (newest first) and `fun clear()`
- `fun phoneState(context: Context): String`, returning `"on"`, `"locked"` or `"off"`

- [ ] **Step 1: Write failing tests:** an added event is the first line and contains both its text and phone state; a new `TrialLog` on the same file returns earlier lines; `clear()` empties both.
- [ ] **Step 2: Run the tests.** Expected: FAIL.
- [ ] **Step 3: Implement `TrialLog` and `phoneState`** using `PowerManager.isInteractive` and `KeyguardManager.isKeyguardLocked`.
- [ ] **Step 4: Declare permissions:** `SYSTEM_ALERT_WINDOW`, `POST_NOTIFICATIONS`, `USE_FULL_SCREEN_INTENT`, `USE_EXACT_ALARM`, `ACCESS_NOTIFICATION_POLICY`, `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`, `ACCESS_BACKGROUND_LOCATION`, `VIBRATE`, `WAKE_LOCK`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `FOREGROUND_SERVICE_LOCATION`, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, `REQUEST_INSTALL_PACKAGES`, `UPDATE_PACKAGES_WITHOUT_USER_ACTION`.
- [ ] **Step 5: Build the checklist.** One row per item in the spec's setup table, showing on or off, with a button that opens the exact settings page. Recheck in `onResume`. Ask for precise location before background location, because Android requires that order. Include the "Allow restricted settings" instructions. Below it show the version, the log and a **Share log** button (plain text).
- [ ] **Step 6: Run** `./gradlew testDebugUnitTest assembleDebug`. Expected: success.
- [ ] **Step 7: Commit** `Add trial log and permission checklist`.

### Task 3: Service, SOS button, siren and location

**Files:** Create `VolumeGuard.kt`, `Siren.kt`, `TrialService.kt` and `VolumeGuardTest.kt`. Modify `MainActivity.kt` and the manifest.

**Interfaces:**
- Consumes: `HoldDetector`, `TrialLog`, `phoneState`.
- Produces:
  - `interface AlarmVolume { var level: Int; val max: Int }`
  - `interface SavedVolume { var value: Int? }`, backed by `SharedPreferences`
  - `class VolumeGuard(volume: AlarmVolume, saved: SavedVolume)` with `fun raise()` and `fun restore()`
  - `class Siren(context: Context, guard: VolumeGuard)` with `fun start()`, `fun stop()` and `val sounding: Boolean`
  - `TrialService.trigger(context: Context, source: String)`

- [ ] **Step 1: Write failing `VolumeGuard` tests** using fakes with level 3 and max 15:

```kotlin
@Test fun raisesThenRestores() { g.raise(); assertEquals(15, v.level); g.restore(); assertEquals(3, v.level) }
@Test fun secondRaiseKeepsOriginal() { g.raise(); g.raise(); g.restore(); assertEquals(3, v.level) }
@Test fun restoresAfterProcessDeath() {
  g.raise(); VolumeGuard(v, saved).restore(); assertEquals(3, v.level); assertNull(saved.value)
}
@Test fun restoreWithoutRaiseDoesNothing() { g.restore(); assertEquals(3, v.level) }
```

- [ ] **Step 2: Run the tests.** Expected: FAIL. Implement `VolumeGuard`, then rerun. Expected: PASS.
- [ ] **Step 3: Implement `Siren`.** Generate a looping 700 to 1500 Hz sweep and play it with `AudioTrack` using `USAGE_ALARM`. Vibrate with `USAGE_ALARM` attributes, repeating 400 ms on and 200 ms off. `start()` does nothing if already sounding.
- [ ] **Step 4: Implement `TrialService`** as a `specialUse` foreground service started by a **Start** button in the visible app. `onCreate` calls `VolumeGuard.restore()`. It shows the SOS button with `TYPE_APPLICATION_OVERLAY`, polling `HoldDetector` every 50 ms while touched. A tap shows "Hold for SOS".
- [ ] **Step 5: Implement `trigger`.** Log the source and phone state. Ignore and log it if the siren is already sounding. Otherwise start the siren and show a red banner with a **Stop** button, flashing at 2 Hz. If locked, also post a full-screen notification that opens a show-when-locked activity with the same **Stop** button. Add the `location` service type, request one precise fix, and log "location fix, accuracy N m, after N s" or the exception name. Stop everything after 20 seconds.
- [ ] **Step 6: Add a "Siren in 15 seconds" button,** so the tester can leave the app or lock the phone first. Hold a partial wake lock for the wait. Two seconds after each start, log the alarm volume and whether `AudioManager.activePlaybackConfigurations` includes `USAGE_ALARM`. Label this "player active", since a muted player can still be listed: the tester's ear decides.
- [ ] **Step 7: Run** `./gradlew testDebugUnitTest assembleDebug lintDebug`. Expected: success with no lint errors.
- [ ] **Step 8: Commit** `Add trial SOS button, siren and location check`.

### Task 4: Volume-down x3

**Files:** Create `VolumeKeyService.kt`, `ScreenOffVolume.kt`, `res/xml/volume_key_service.xml`. Modify the manifest, `TrialService.kt`, `MainActivity.kt`.

**Interfaces:**
- Consumes: `TriplePressDetector`, `TrialService.trigger`, `TrialLog`.
- Produces: `class ScreenOffVolume(context: Context, onTriple: () -> Unit)` with `fun enable()` and `fun disable()`.

- [ ] **Step 1: Implement `VolumeKeyService`** with `canRequestFilterKeyEvents` and `flagRequestFilterKeyEvents`, no window-content access, and `isAccessibilityTool` false. Pass volume-down events to the detector using `event.eventTime`; volume-up calls `reset()`. Always return `false` so the volume still changes. Trigger with source `"volume-accessibility"`. Log each press so partial detection is visible.
- [ ] **Step 2: Implement `ScreenOffVolume`** as an off-by-default switch labelled "Experimental: screen-off method". It holds an active `MediaSession` with a remote `VolumeProvider` while the screen is off. Each `onAdjustVolume(-1)` feeds its own `TriplePressDetector`, with source `"volume-media-session"`, and is passed on with `AudioManager.adjustStreamVolume`. Disable it when the screen turns on.
- [ ] **Step 3: Run** `./gradlew testDebugUnitTest assembleDebug lintDebug`. Expected: success.
- [ ] **Step 4: Commit** `Add trial volume triggers`.

### Task 5: Self-update

**Files:** Create `Updater.kt`, `UpdateReceiver.kt`, `trial/build-trial.sh`. Modify `MainActivity.kt`, `app/build.gradle.kts`, the manifest.

**Interfaces:** Produces `class Updater(context: Context)` with `fun installBundledUpdate()`; Gradle property `trialVersion` (Int, default 1) setting `versionCode` and `versionName`.

Downloading is ordinary; installing without a tap is the risk. Version 1 therefore carries version 2 inside it.

- [ ] **Step 1: Implement `Updater`** with a `PackageInstaller` session, `USER_ACTION_NOT_REQUIRED`, reading `assets/update.apk`. On `STATUS_PENDING_USER_ACTION`, log "update asked for a tap" and open the supplied prompt. Log any failure message.
- [ ] **Step 2: Implement `UpdateReceiver`** for `MY_PACKAGE_REPLACED`. Log "updated to version N", then try to restart `TrialService` and log the result.
- [ ] **Step 3: Write `build-trial.sh`:** build version 2 without the asset, copy it to `assets/update.apk`, build version 1, write `trial/build/duress-trial-v1.apk`, then delete the asset. Use `set -euo pipefail`.
- [ ] **Step 4: Verify.** Run `./build-trial.sh`. With `aapt2 dump badging`, confirm the outer APK is version 1 and the extracted `assets/update.apk` is version 2, both `com.civicmaps.duress.trial`. With `apksigner verify --print-certs`, confirm the certificates match.
- [ ] **Step 5: Commit** `Add trial self-update`.

### Task 6: Phone test

**Files:** Create `docs/trial/checklist.md`; after testing, `docs/trial/results.md`.

- [ ] **Step 1: Write the checklist** in plain language, with pass, fail and notes columns:
  1. Install in the personal profile and complete every permission. Note any blocked by policy.
  2. Hold SOS from the home screen, another app, the camera and a full-screen video.
  3. Drag SOS slowly for three seconds: no alarm.
  4. Volume-down x3 with the screen on, locked with the screen on, screen off, during a call, and with music playing.
  5. Repeat the screen-off test with the experimental method on. Check that music volume still behaves.
  6. Hold volume-down, then press down, up, down, down: no alarm.
  7. "Siren in 15 seconds" while in another app, locked, on silent, and in Do Not Disturb: loud, vibrating and flashing each time. The original volume returns.
  8. Each alarm logs a location fix, including when locked.
  9. Turn work apps off and repeat one siren test.
  10. Install the update: note whether Android asks for a tap, and whether SOS returns by itself.
  11. Restart the phone and note whether each permission is still on.
  12. Share the log.
- [ ] **Step 2: Send the APK and checklist to the owner.** Stop here for their results.
- [ ] **Step 3: Record the results** and update the spec wherever the phone behaved differently.
- [ ] **Step 4: Decide with the owner.** The SOS button, background siren and background location must pass to continue unchanged. If screen-off volume presses fail with both methods, record the limit and agree an alternative. If updates need a tap, the design already allows that.

## Plans that follow

Each is written after the one before it, using what was learned:

1. Sign-on, administrator page, guided setup and readiness.
2. Raise, receive, acknowledge and cancel, including push and overnight tests.
3. Live map, routes, ETAs and location deletion.
4. Over-the-air updates and release signing.
5. Pilot.
