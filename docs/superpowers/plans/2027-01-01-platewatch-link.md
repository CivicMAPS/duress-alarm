# PlateWatch link plan

**Status: waiting for the owner's approval.** Nothing here is built. It changes two repositories, this one and PlateWatch, in two pull requests.

**Goal:** a client licensed for both products can switch on one link, so an alarm raised in either app is one Code 1 in both.

**Asked for by the owner on 1/1/2027.** The rules are in the design, "On its own, or with PlateWatch" (`docs/superpowers/specs/2026-12-31-duress-alarm-design.md`). This plan adds how, and two changes to those rules that need a decision.

## What it gives

- PlateWatch's SOS is on its scan and map screens, and volume down x3 works while PlateWatch is on screen. With the link, the floating SOS button and volume down x3 of this app raise the same Code 1 from any screen while the officer is signed on here.
- PlateWatch dispatch sees and closes it in the console they already use.
- Without the link, or with only one product, nothing changes.

## How

**The Duress Alarm server does all the talking.** PlateWatch only answers.

| | Duress Alarm server | PlateWatch server |
|---|---|---|
| Alarm raised here | Sends it to PlateWatch, and retries until answered | Raises a Code 1 with the same ID |
| Code 1 raised in PlateWatch | Asks for changes every 2 seconds, and raises the alarm here | Answers from the change list it already keeps |
| Ended in either | Passes it on | Closes, or reports it closed |

Why one way: one key, one place that retries and one place that warns. PlateWatch needs no new outgoing calls. The cost is up to 2 seconds for an alarm that starts in PlateWatch.

## Rules

- Each app raises its own alarm first. The link can fail without delaying either.
- One active alarm per officer. If both apps raise one from the same volume presses, they are joined, not doubled.
- Officers are matched by officer number. If a number exists only in PlateWatch, its Code 1 stays in PlateWatch and the administrator page here shows a warning. If it exists only here, PlateWatch still raises the Code 1, with the number.
- A soft Code 1 is not passed on until it becomes a Code 1.
- The same phone may sound from both apps. Acknowledging here also silences PlateWatch on that officer's phones.
- Switching the link off during an alarm takes effect when that alarm ends.
- If PlateWatch does not answer for 30 seconds, the administrator page says so. Alarms here go on as usual.

## Switching it on

1. CivicMAPS marks the client as licensed for PlateWatch (`set-client --platewatch on`, which exists).
2. CivicMAPS makes a link key for the client on the PlateWatch server and saves it on the Duress Alarm server. It is kept encrypted here and only as a hash there, belongs to one client, and can be replaced.
3. The client's administrator turns on "Share Code 1 with PlateWatch" in Settings. The switch checks the link first and says what is wrong if it does not work.

## Decisions for the owner

**1. Should PlateWatch dispatch see where the officer is?** The approved design says positions never cross the link. Then a Code 1 raised from this app shows dispatch a name but no place.
Recommended: send the newest position only, while the alarm is active. PlateWatch keeps no trail for these and deletes the position when the alarm ends, which keeps this app's promise.

**2. Cancelling in PlateWatch.** This app asks for the fingerprint or PIN, so that an attacker holding the phone cannot silence an alarm. PlateWatch does not ask. Linked, a cancel there would end the alarm here and go around that check.
Recommended: PlateWatch asks for the same unlock before an officer cancels a Code 1. It already has the code to ask for it.

## Tasks

- [ ] **1. PlateWatch: three requests for the link** (raise, close, changes since), with the key check, in its own PR under PlateWatch's own workflow. Tests: a wrong key or another client's key is refused; sending twice raises once; an officer's open Code 1 is joined; no position is left after closing.
- [ ] **2. PlateWatch: unlock before cancelling,** if decision 2 is yes.
- [ ] **3. Here: sending.** An alarm and its end are saved for sending in the same step that records them, so a restart loses nothing. Tests: PlateWatch away, slow, and back; an alarm here is as fast with PlateWatch away as without the link.
- [ ] **4. Here: receiving.** One server at a time asks for changes. Tests: two servers raise one alarm; both apps at once make one alarm; dispatch closing it ends it on every phone; an unknown number warns.
- [ ] **5. Here: the switch and the warning** in Settings, as already drawn.
- [ ] **6. Proof:** both real servers run together in a test. Then on the phone: volume down x3 with PlateWatch open, SOS in each app, and closing from each side.

PlateWatch is deployed first, then this server. The phone app here does not change unless decision 1 or the joined alarm needs new wording.

## Left out

Shared sign-in, shared duty status, and a shared administrator page. Each app keeps its own. None is needed for one Code 1 in both.
