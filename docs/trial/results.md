# Phone trial results

## Round 1 (31/12/2026, trial version 1, then its version 2 update)

Taken from the app's log. The tester's own pass or fail notes are still to come, so "heard" and "seen" are not confirmed here.

| What | Result |
|---|---|
| Volume-down x3, screen off (media session method) | **Fired once**, under a second after the screen went off. Not yet shown after a longer sleep. In an earlier attempt the log shows only one press |
| Volume-down x3, screen on or lock screen (accessibility method) | **Not tested**: the accessibility permission was off |
| SOS button | 2 alarms and 11 presses read as drags. Fault in the app: it allowed only a few millimetres of thumb movement. Fixed in version 3 |
| Siren started with the screen off | Player active at full alarm volume, twice (timer and volume keys). Do Not Disturb was off each time |
| Alarm screen over the lock | The screen came on within a second of both screen-off alarms |
| Alarm volume put back | Not proven: it was already at maximum |
| Location, screen off or locked | A new fix in under a second each time, but coarse: 66 m, 200 m and 304 m |
| Location, screen on | 5 m, 9 m and 143 m, in 0.4 to 1.2 s. Two alarms were ended within about a second, before a fix |
| Self-update | Installed, with a tap. Two requests went in one second apart, and Android allows one silent update every 30 seconds, so this does not show whether a single request needs a tap |
| Second update request | Refused about 90 seconds later: `INSTALL_FAILED_VERIFICATION_FAILURE`, "Install not allowed". Which check on the phone refused it is not known |
| SOS button back after the update | Not clear: the service started 33 seconds later, and the log does not say whether that was automatic |
| Restart, phone call, music, silent mode, work apps off | Nothing in the log identifies these |

## What this changes in the real app

- Holding SOS must tolerate a rolling thumb. Only leaving the button counts as a drag.
- The first location is often coarse. Show its accuracy circle, and keep updating until it is good.
- Only one update request at a time, and never two within 30 seconds.
