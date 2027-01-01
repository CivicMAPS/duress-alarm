# Phone test: alarms

For the S26 Ultra, with the test copy ("Duress TEST") version 0.2.0. **Keep using your radio. This is not for emergencies yet.**

Before you start:

- The test server must have been updated first. With the old server every alarm stays "Not sent yet".
- Uninstall the old test copy, install the new one in the personal profile, sign on and finish setup.
- Use invented officers, never real ones. Do not post screenshots that show a real name or place.
- Warn people nearby: the siren is loud.

## Part 1: one phone

With nobody else signed on, a sent alarm says "No other phone can sound your alarm". That is right.

| # | Do this | Expect |
|---|---|---|
| 1 | Open the app | "Ready", and the red SOS button over every app |
| 2 | Tap the SOS button once | Only "Hold for SOS" |
| 3 | Hold it for 1 second | Two short pulses, no sound, and the button says SENT |
| 4 | Open the app, then Cancel alarm, choose a reason, use your fingerprint | "Alarm ended" |
| 5 | Raise one. Cancel it, but dismiss the fingerprint check | The alarm stays active |
| 6 | Cancel it with your PIN instead of your fingerprint | "Alarm ended" |
| 7 | Press volume down 3 times quickly: with the screen on, with the screen off, and locked. Cancel after each | An alarm each time |
| 8 | The same with the camera, music, a phone call and PlateWatch open | Note which ones work. Some may not. Hold the SOS button to see that it always does |
| 9 | Aeroplane mode on. Raise an alarm, wait 20 seconds, then turn it off | "Not sent yet" and repeated long buzzes, then two short pulses by itself |
| 10 | Aeroplane mode on. Raise an alarm, restart the phone, unlock it, then turn aeroplane mode off | It is sent without opening the app |
| 11 | Settings, Test siren and vibration. Do it with the phone on silent too | 3 seconds, loud. Your alarm volume is as before |
| 12 | Turn Do Not Disturb on with Alarms allowed, then with Alarms blocked | Allowed: Ready. Blocked: "Do Not Disturb can block alarms", and "Fix now" opens the right page |
| 13 | Raise an alarm and close it from the administrator page | The phone says it was closed by an administrator. Records shows it with your reason |
| 14 | Raise an alarm. Aeroplane mode on, cancel it, then hold the SOS button again. Turn aeroplane mode off | The button goes back to SOS after the cancel, then SENDING, then SENT. The first alarm is in Records and the second is active |
| 15 | During "Test siren and vibration", press volume down 4 times quickly | No alarm is raised |

## Part 2: two phones

Needs a second S26 Ultra, signed on as a second invented officer. "A" raises, "B" receives.

| # | Do this | Expect |
|---|---|---|
| 16 | B in use, in any app. A raises | B: siren, vibration and a flashing red banner within a second or two |
| 17 | B: Acknowledge and respond | B goes quiet and opens the alarm. A: one strong pulse, a pop-up with B's name, and the button counts 1 |
| 18 | B locked, screen off. A raises | B: the screen lights up with the red page |
| 19 | B: acknowledge without unlocking | "You are responding" |
| 20 | B in use. A raises. Press B's power button without acknowledging | The siren continues and the red page appears on the locked screen |
| 21 | Leave B locked and still for an hour, not charging. A raises | The same as 18. Note how many seconds it took |
| 22 | B on silent, and in Do Not Disturb with Alarms allowed. A raises | The siren still sounds |
| 23 | A raises and B does not answer. A cancels | B goes quiet, and its volume is as before |
| 24 | B in aeroplane mode. A raises. Turn it off on B | B sounds when it reconnects |
| 25 | Both raise at the same time | Neither sounds while its own alarm is active. Each sees the other under "Your alarm", and "No other phone can sound your alarm". Each sounds for the other after cancelling its own |
| 26 | Drag B's SOS button to the top of the screen. A raises | The button moves below the banner and can still be held |
| 27 | B: keep pressing volume down while the siren sounds, also just after A cancels | B raises no alarm |

## Part 3: the administrator page, one phone

| # | Do this | Expect |
|---|---|---|
| 28 | Administrator page open on Officers, sound on. Raise an alarm | Within about 5 seconds: a red CODE 1 banner with the name, and a repeating sound. "Open alarm" opens it and stops the sound |
| 29 | Alarm still active. Open another page | The banner stays, without sound, until the alarm ends |
| 30 | Reload the administrator page | "Sound is off. A new alarm will be silent here." goes at your first click |

## Part 4: linked to PlateWatch, one phone

First: both servers deployed, the link switched on in Settings, and the same officer number signed on in both apps.

| # | Do this | Expect |
|---|---|---|
| 31 | Hold SOS here | The Code 1 shows in the PlateWatch console within about 2 seconds, with the officer's place |
| 32 | Close it in the PlateWatch console | It ends on the phone within about 3 seconds. The place is gone from the console |
| 33 | Press SOS in PlateWatch | This app shows your alarm within about 3 seconds. The PlateWatch console shows one Code 1, not two |
| 34 | Cancel in PlateWatch | It asks for your fingerprint or screen lock first. Then it ends in both |
| 35 | PlateWatch on its map. Press volume down 3 times | One Code 1 in each, and cancelling here ends both |

Send back the numbers that did not match, and what you saw.
