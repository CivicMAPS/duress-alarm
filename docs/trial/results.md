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

## What this changes in the real app

- Holding SOS must tolerate a rolling thumb. Only leaving the button counts as a drag.
- The first location is often coarse. Show its accuracy circle, and keep updating until it is good.
- A repeated press must never leave a second alarm waiting (found by Codex, seen in the log).
- Warn during setup if the app is not in the personal profile.
- Do not declare accessibility, notification listener or SMS access: Play Protect would block the install.
- Do not rely on Android's "you were updated" message alone: the officer would be unprotected without knowing. Check independently that the service is running, and have the server flag a signed-on phone that goes quiet.
- Only one update request at a time, and never two within 30 seconds.
