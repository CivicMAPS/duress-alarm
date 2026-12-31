# Phone trial results

## Round 1 (31/12/2026, trial version 1, then its version 2 update)

Taken from the app's log and the owner's answers.

| What | Result |
|---|---|
| Volume-down x3, screen off (media session method) | **Fired once**, under a second after the screen went off. Not yet shown after a longer sleep. The owner confirms three presses with the phone locked. A single press logged earlier was not a missed trigger |
| Volume-down x3, screen on or lock screen (accessibility method) | **Not tested**: the accessibility permission was off |
| SOS button | 2 alarms and 11 presses read as drags. Fault in the app: it allowed only a few millimetres of thumb movement. Fixed in version 3 |
| Siren started with the screen off | Player active at full alarm volume, twice (timer and volume keys). Do Not Disturb was off each time |
| Siren heard | Yes, at a reasonable volume, and distinct from other sounds in general use (owner) |
| Alarm screen over the lock | The screen came on within a second of both screen-off alarms |
| Alarm volume put back | Not proven: it was already at maximum |
| Location, screen off or locked | A new fix in under a second each time, but coarse: 66 m, 200 m and 304 m |
| Location, screen on | 5 m, 9 m and 143 m, in 0.4 to 1.2 s. Two alarms were ended within about a second, before a fix |
| Self-update | Installed, with a tap. Two requests went in one second apart, and Android allows one silent update every 30 seconds, so this does not show whether a single request needs a tap |
| Second update request | Refused about 90 seconds later: `INSTALL_FAILED_VERIFICATION_FAILURE`, "Install not allowed". Which check on the phone refused it is not known |
| SOS button back after the update | The owner saw it on screen. The service started 33 seconds after the update, and the log does not say whether that was automatic; round 2 records it |
| Restart, phone call, music, silent mode, work apps off | Nothing in the log identifies these |

## Installed in Secure Folder, not the personal profile

The owner's screenshot of version 5 carries what looks like the Secure Folder badge, so round 1 probably ran there too. A user of another app reports that Android's settings offer no accessibility switch for apps installed only in Secure Folder ([report](https://github.com/d4rken-org/sdmaid-se/issues/824)), which would explain why Volume button access stayed off. Round 2 runs in the personal profile.

Version 5 was installed by hand over version 2, and its service restarted by itself in under a tenth of a second.

## Blocked in the personal profile

Google Play Protect refused version 5: "App blocked to protect your device", with no way past it. [Google's guidance](https://developers.google.com/android/play-protect/warning-dev-guidance) says it blocks apps opened from a browser, messaging app or file manager if they declare accessibility, notification listener or SMS access. The trial declared accessibility access for volume-down x3.

Version 7 drops it. The media session method, which fired with the screen off in round 1, now runs with the screen on too. Android's source shows its limit: another app that starts playing media takes the keys, and calls and some apps such as the camera may use them first. Round 2 measures this.

## Round 2 (31/12/2026, version 7, then its version 8 update)

Taken from the app's log. Includes the owner's answers.

| What | Result |
|---|---|
| Install in the personal profile | **Works.** The app reports it is in the personal profile, and every setting it can check is on |
| Volume-down x3 | **4 out of 4**: three with the screen off, one with it on. All 12 presses were seen. Not tested: a long sleep, other apps, music, calls, camera |
| SOS button | 3 alarms. The 6 drags were deliberate: the owner was checking the button moves on top of other apps. No failed hold reported |
| Siren | Player active at full alarm volume in all 3 alarms that lasted long enough to check |
| Low alarm volume, Do Not Disturb | **Not tested**: volume was at maximum and Do Not Disturb off. The first "Siren in 15 seconds" was cancelled when another alarm ended first, which is by design. The log ends before the second was due |
| Location | Screen on: 5 m, 26 m and 44 m. Off or locked: 4 m, 16 m and 265 m. All in 0.7 to 1.2 s |
| Self-update | Installed, and the app was never asked to show a tap |
| Service back after the update | **No.** It stayed off until Start was pressed, 27 seconds after the request. The owner saw no message and did not close the app. The new version never logged Android's "you were updated" message. Cause unknown |

Version 9 logs why Android started the app and why it last ended, and checks for five minutes after an update that the service is running.

## Round 3 (31/12/2026, version 9, then its version 10 update)

Taken from the app's log.

| What | Result |
|---|---|
| Version 9 installed by hand over version 8 | Service started by itself within 0.1 s. Android logged the old version's end as an ordinary update |
| Version 9 updated itself to 10 | Took 6 s, with no tap logged. **The service did not come back.** Android logged the end as `[FORCE STOP] ... due to pkg removed`, and its update message never came |
| Timed check | Ran in version 10, 30 s after the request, so it survives an update. The app had been opened and Start pressed by then, so it had nothing to restart |
| Volume-down x3 | 4 out of 4 (two with the screen off, two on). 8 out of 8 in the personal profile so far |
| SOS button | 1 alarm. The other touches were 0.1 to 0.3 s, too short to be holds |
| Location | 300 m on all four fixes, in 0.7 to 1.5 s. The trial stopped at the first fix, so it does not show whether accuracy improves |
| Low alarm volume, Do Not Disturb, long sleep, music, camera, calls | Still not tested. "Siren in 15 seconds" was cancelled by another alarm again |

**Likely cause of the update fault.** In Android's source, replacing an app can force-stop it ("pkg removed"). That cancels the service's automatic restart and clears messages waiting for the app. This fits both failed updates, but only the second logged the reason, and why the installs by hand escape it is not proven.

Version 11 remembers that the service should be on. It restores it from a check every 10 seconds after an update request, and whenever the app is opened. It also logs location accuracy as it improves.

## Round 4 (31/12/2026, version 11, then its version 12 update)

Taken from the app's log.

| What | Result |
|---|---|
| Version 11 updated itself to 12 | Took 6 s, with no tap logged. Force-stopped as before (`pkg removed`), and no update message |
| Service restored on opening the app | **Works**: running 0.15 s after the app opened, without pressing Start |
| Service restored by the timed check | **Not proven.** The app was opened 3 s after the update, 1.6 s before the check ran. The check did run in the new version |
| Volume-down x3 | 2 out of 2, screen off. 10 out of 10 in the personal profile so far |
| SOS button | 2 alarms |
| Location | 300 m on both fixes. Every alarm was ended within 2 s, so still no evidence on whether it improves |

Version 13 adds a locked test that runs the siren from a low alarm volume, a full-length alarm and an update with nobody touching the phone.

## Round 5 (31/12/2026, version 13, then its version 14 update)

Taken from the app's log and the owner's answers.

| What | Result |
|---|---|
| Update without opening the app | **Works.** The service was back within a second or so of the install, and the owner saw the SOS button before opening the app. This time Android sent its update message and did not force-stop the app, so the force stop does not happen every time |
| Timed check after an update | Ran in the new version again, 3 updates out of 3. It has never yet had to do the restarting |
| Siren from a low alarm volume | **Works.** Volume 1 went to 15 for the siren, back to 1, then to the owner's 15. The owner says it was loud |
| Alarm screen over the lock | **Missing once.** In the locked test the siren played but the log never shows the alarm screen, and the screen was still off 2 s in. It appeared 1.4 minutes later in the next test. Cause unknown |
| Location | First fixes of 513 m and 129 m. The 513 m one did not improve by a fifth or more in 10 s |

The locked test's alarm was stopped by hand after 10 s, and **Install version 14** was pressed by hand just before the test did it.

Version 15 opens the alarm screen itself if Android has not within 1.5 s, logs power saving at each alarm, and asks for GPS as well as Android's combined location. Android's power saving can switch location off or limit it when the screen is off or the app is in the background.

## Round 6 (31/12/2026, version 15, then its version 16 update)

Taken from the app's log only.

| What | Result |
|---|---|
| Timed check after an update | **Works on its own.** Android force-stopped the app for the update and sent no update message. The check restarted the service about 5 s after the install, before the app was opened |
| Timed check after the service was switched off | **Works.** Back after 10 s with the screen off. The log was shared before a second try could finish |
| Alarm screen over the lock | Appeared 0.5 s after volume-down x3 with the screen off, without the new fallback. The one miss in round 5 is still unexplained |
| Location | 300 m from Android's combined location after 0.7 s, twice. Both alarms were stopped within 4 s, so GPS had no time to answer |
| Power saving | Off, with no location limit, so it does not explain the 300 m |

Location is not a blocker: round 1 had fixes of 4 m and 16 m with the phone locked.

Version 17 replaces the locked test with a silent one-minute location test that also counts satellites, restarts the service after a phone restart, and logs the alarm volume at each start.

**The trial has answered the questions that could have changed the design.** Not tested: long sleep, music, camera and phone calls. These move to the real app's phone tests.

## What this changes in the real app

- Holding SOS must tolerate a rolling thumb. Only leaving the button counts as a drag.
- The first location is often coarse. Show its accuracy circle, and keep updating until it is good.
- A repeated press must never leave a second alarm waiting (found by Codex, seen in the log).
- Warn during setup if the app is not in the personal profile.
- Do not declare accessibility, notification listener or SMS access: Play Protect would block the install.
- An update can force-stop the app and lose Android's "you were updated" message, leaving the officer unprotected without knowing. Remember that the officer is signed on, and restore the service from exact alarms and on opening. Check independently that the service is running, and have the server flag a signed-on phone that goes quiet.
- Check that the alarm screen really appeared, and open it directly if not.
- Readiness must check power saving. Android can limit location with it on; the trial only ran with it off.
- Only one update request at a time, and never two within 30 seconds.
