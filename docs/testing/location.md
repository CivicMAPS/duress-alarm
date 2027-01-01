# Phone test: location

For the S26 Ultra, with the test copy ("Duress TEST") version 0.4.0. **Keep using your radio. This is not for emergencies yet.**

Before you start:

- **The test server must have been updated first.** With the old server this version loses its connection whenever it sends a position.
- Use invented officers, never real ones. Do not post screenshots or write down where you were.
- Warn people nearby if a second phone is signed on: its siren is loud.

## Part 1: one phone

Cancel the alarm after each test.

| # | Do this | Expect |
|---|---|---|
| 1 | Open Settings, Location on the phone, with no alarm | Duress TEST has not used location since your last alarm |
| 2 | Outdoors, raise an alarm and open the app | "Finding your position", then "Colleagues can see where you are" with a distance in metres and an age. Note how many seconds it took |
| 3 | Keep it open for a minute | The age stays at a few seconds |
| 4 | The same indoors, away from windows | The same, or a larger distance in metres. After 30 seconds without a position: "Colleagues cannot see where you are yet" |
| 5 | Lock the phone, raise with volume down 3 times, put it in your pocket and walk for 2 minutes. Then open the app | "Colleagues can see where you are", a few seconds old |
| 6 | During an alarm, aeroplane mode on for 1 minute, then off | After 30 seconds: "Your position is … old", and the age keeps counting. Current again within about 10 seconds of turning it off |
| 7 | During an alarm, turn Location off in the quick settings | "Location is off or limited. Your position may stop updating." After 30 seconds: "Your position is … old". The alarm stays active |
| 8 | Press "Fix now" there and turn Location on | The warning goes, and your position comes back |
| 9 | Turn Location off, then raise an alarm | It is sent as quickly as always |
| 10 | Cancel the alarm, then look at the phone's status bar | The location sign is gone |

## Part 2: two phones

Needs a second S26 Ultra, signed on as a second invented officer. "A" raises, "B" receives. Stand at least 200 m apart outdoors.

| # | Do this | Expect |
|---|---|---|
| 11 | A raises. B opens the app but does not acknowledge | "Position found", how exact it is and how old. No distance yet |
| 12 | B acknowledges | A straight-line distance that is about right |
| 13 | A looks at the pop-up, then opens the app | B's distance and its age |
| 14 | A walks 200 m | B's distance follows within a few seconds |
| 15 | B: Open in Google Maps | Driving directions to A |
| 16 | A: aeroplane mode on for 1 minute | B, after 30 seconds: an amber "Position is … old", and "… to last position" |
| 17 | B: turn Location off | B sees "Location is off or limited", and after 30 seconds no distance. A still sees that B is responding |
| 18 | A cancels | B: "Alarm ended", and "All locations from this alarm have been deleted" |

## Part 3: the map and arrival times

Needs both Google keys: the map's (`android/README.md`) for steps 19 to 23, the routes' (`deploy/aws/README.md`) for steps 24 to 28. Steps 24 to 28 need two phones, at least 2 km apart by road. Without the keys the app shows the pages of parts 1 and 2.

| # | Do this | Expect |
|---|---|---|
| 19 | Raise an alarm outdoors and open the app | A dark map with your mark, "You", and a circle |
| 20 | Move and zoom the map, then wait 10 seconds | It stays where you put it |
| 21 | Aeroplane mode on for 1 minute | The map stays, streets may be missing. The age keeps counting |
| 22 | Cancel, raise again with aeroplane mode on, and open the app | It opens at once, with or without streets. Turn aeroplane mode off: the alarm is sent |
| 23 | B acknowledges an alarm from A | B sees both marks with names, and A sees B |
| 24 | A looks at the pop-up when B acknowledges | First the distance, then "… min away" |
| 25 | B looks at the page | Minutes, the distance "by the fastest route", and a light line along the streets |
| 26 | B drives towards A, with someone else driving | The minutes and the line follow, at the latest after about 30 seconds |
| 27 | A: aeroplane mode on for 1 minute | B, after 30 seconds: "… min to last position" |
| 28 | B walks the last few hundred metres | Minutes, now "on foot" when that is faster |

Send back the numbers that did not match, and what you saw.
