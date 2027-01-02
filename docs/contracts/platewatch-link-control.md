# Contract: linking and unlinking Duress Alarm and PlateWatch from CivicMAPS Platform

**Status: agreed by both sides and approved by the owner, 2 January 2027.** The calls are as in draft 4. This version adds the owner's answers and how the set-up key is written.

**What the owner asked for (2/1/2027):** the link can be removed when a licence has ended, and linking and unlinking work from the CivicMAPS operator console without the AWS terminal. The console is CivicMAPS Platform.

**Licences (owner, 2/1/2027):** CivicMAPS Platform is where licences are deployed and handled for all CivicMAPS products and services. So the Platform holds the licence for the link and its end date. Duress Alarm and PlateWatch keep no licence record: they only do what they were last told. Licences for anything other than this link are outside this contract.

This adds to the link that is live. The exchange of alarms, `POST /api/duress-link/<council>/<branch>`, does not change.

## Rules that always hold

1. **Each product stands alone (owner, 2/1/2027).** Each runs on its own licence, and the link is an optional addition that a client can have or not have. An alarm never depends on any of this: raising, receiving and ending an alarm in either product works the same whatever state the link is in, also halfway through a link or unlink, and with the Platform or the other product away.
2. **Unlinking never cuts off an alarm under way.** A shared alarm stays shared until it has ended in both. Nothing new is shared from the moment of unlinking.
3. **Linking does not start sharing.** It makes sharing possible. The client's administrator turns it on in Settings, as now. After an unlink the switch is off, and a new link starts with it off.
4. **A key is used for one link only.** Each link gets a new key. Unlinking deletes it on both servers.
5. **No officer, place or alarm detail reaches the Platform.** It gets one number: how many shared alarms are open.
6. **Nothing is reported as done before it is.** A link or unlink that stopped halfway shows as `linking` or `unlinking`, goes on by itself, and can safely be asked for again.

## Who talks to whom

```
operator's browser -> Platform server -> Duress Alarm server -> PlateWatch server
```

- The Platform talks only to Duress Alarm. So one server owns the state of a link and finishes what it started, also after a restart or hours without PlateWatch.
- The browser never holds any of the keys below and never calls Duress Alarm.

| Key | Held by | Checked by, as a SHA-256 only | Used for |
|---|---|---|---|
| Platform key | Platform server | Duress Alarm | Part 1 |
| Set-up key | Duress Alarm server | PlateWatch | Making a link (part 2) |
| Link key, one for each link | Duress Alarm server, sealed | PlateWatch branch, as now | Sharing alarms, and removing the link (part 2) |

- Each is 32 random bytes, written in base64url or hexadecimal (43 or 64 characters), sent as `Authorization: Bearer <key>`, over HTTPS only. Hashes are compared in constant time. No key is ever logged, shown or returned.
- The first two are set up once. Until its hash is set, a server answers 404 `not_available` to what that key opens. So each side can be deployed before the next one is ready.
- The Platform key and the set-up key are for CivicMAPS servers only. No council sign-in, in either product, is ever accepted in their place, and none of the three keys works in place of another.
- The link key is never given to a person or to the Platform. PlateWatch gets its SHA-256, and the key itself only as the `Authorization` of Duress Alarm's own calls, as today.
- Duress Alarm also has PlateWatch's address in its settings. A request can name a council and branch, never an address.

## Which council is which

The three products name a council differently, so a match is never guessed from a name or a web address.

| In | Known by |
|---|---|
| CivicMAPS Platform | Its own council record |
| Duress Alarm | Client `id`. The `code` is what people type, and is shown for recognition only |
| PlateWatch | `council` and `branch`, as in the address of the link |

- **The Platform keeps the match:** for one of its councils, one Duress Alarm client `id` and one PlateWatch council and branch. An operator sets it once, choosing the client from the list in part 1, and confirms it with all names on the screen.
- The Platform refuses a client, or a council and branch, that is already matched to another council. The match cannot be changed while the state is anything but `not_linked`.
- Duress Alarm refuses a client that does not exist, and PlateWatch a council or branch that does not exist or is already linked. So a wrong match can fail, but cannot replace another council's link.
- For the live link, the operator sets the match once. The Platform checks it against the `council` and `branch` that Duress Alarm reports, and refuses a different one.

## Part 1: Platform to Duress Alarm

Times are ISO 8601 in UTC. Every answer is JSON. Errors are `{ "error": "<code>" }`. Unknown fields in a request are refused (400); unknown fields in an answer are ignored.

### The link, as every call returns it

```json
{
  "client": { "id": "7c0e…", "code": "TEST", "name": "Test client", "status": "active" },
  "link": {
    "state": "linked",
    "linkId": "1b9d…",
    "council": "abc",
    "branch": "parking",
    "since": "2027-01-02T03:45:00.000Z",
    "sharing": true,
    "lastContactAt": "2027-01-02T05:00:00.000Z",
    "waitingFor": null,
    "openSharedAlarms": 0,
    "problem": null
  }
}
```

| `state` | Meaning | `waitingFor` |
|---|---|---|
| `not_linked` | No key on this server. `sharing` is false, `openSharedAlarms` is 0 and every other field is null, except `problem` after a refused link | null |
| `linking` | The key is made. PlateWatch has not yet confirmed it | `platewatch` |
| `linked` | Both have it | null |
| `unlinking` | Nothing new is shared. The keys are still to be deleted | `shared_alarm` or `platewatch` |

- `since` is when the state began.
- `sharing` is the client's own switch.
- `lastContactAt` is the last good exchange of alarms. It stands still while sharing is off, so that is not a fault.
- `openSharedAlarms` counts the shared alarms that, as far as Duress Alarm knows, have not yet ended in both. `waitingFor` is also `shared_alarm` after PlateWatch answered `alarm_open`, even if the count is 0.
- `problem` is about the last try: `platewatch_unreachable`, `key_refused` (PlateWatch no longer holds the key, for example after its own `--off` command), or null. After `key_refused`, unlink and link again. `platewatch_refused` with `not_linked` means that PlateWatch refused a link only after the Link call had already answered `linking`. It stays until the next Link.

### Calls

| Call | Body | Answer |
|---|---|---|
| `GET /api/platform/clients` | | 200 `{ "clients": [ … ] }`, each as above, by code |
| `GET /api/platform/clients/<id>` | | 200, as above |
| `POST /api/platform/clients/<id>/link` | `{ "council", "branch", "operator", "reason" }` | 200, as above |
| `POST /api/platform/clients/<id>/unlink` | `{ "linkId", "operator", "reason" }` | 200, as above |

- `operator` is `{ "id", "name" }` of the signed-in operator, taken from the Platform's session, never from the browser. `reason` is 3 to 500 characters. Both go into the client's record of changes here, with the time.
- `council` matches `^[a-z][a-z0-9-]{1,15}$` and `branch` matches `^[a-z][a-z0-9-]{1,31}$`.
- The Platform waits up to 15 seconds. After no answer it reads the client again rather than assuming anything.

**Link.** It makes a key, saves it as `linking`, gives PlateWatch the hash, and answers `linked`. If PlateWatch does not answer, the call answers `linking` and this server keeps trying. Sending the same link again returns the current state and makes no second key.

**Unlink.** In one step it ends the licence for the link, turns the switch off, and saves `unlinking`. It answers at once. Then this server waits for shared alarms to end, has PlateWatch delete its hash, and deletes the key. Sending it again returns the current state. It also cancels a link that is still `linking`. `linkId` must be the current one, so that a late repeat can never remove a newer link.

| Status | `error` | When |
|---|---|---|
| 400 | `bad_request` | The body does not fit the above |
| 401 | `platform_key` | Wrong or missing key |
| 404 | `not_available` | The Platform key is not set up here |
| 404 | `not_found` | No such client |
| 409 | `setup_missing` | Link: PlateWatch's address or the set-up key is not set up here |
| 409 | `linked_elsewhere` | Link: already linked to another council or branch. Unlink first |
| 409 | `unlinking` | Link: the last unlink has not finished |
| 409 | `link_changed` | Unlink: `linkId` is not the current link. Read the client again |
| 409 | `platewatch_refused` with `reason` | Link: PlateWatch said no, for the `reason` in part 2. Nothing is kept |
| 429 | `too_many_tries` with `retryAfterSeconds` | Too many wrong keys from one address |

## Part 2: Duress Alarm to PlateWatch

### `PUT /api/duress-link/<council>/<branch>/key`, with the set-up key

Body: `{ "keySha256": "<64 lower-case hex digits>" }`

| Status | Body | When | Duress Alarm then |
|---|---|---|---|
| 200 | `{ "linked": true }` | Saved, or this same hash was already there | `linked` |
| 401 | `setup_key` | Wrong or missing set-up key | Refused: see below |
| 404 | `not_found` | No such council or branch, or the set-up hash is not set here | The same |
| 409 | `already_linked` | The branch has a different hash. It is left as it is | The same |
| 422 | `invalid` | Not a hash | The same |
| Anything else, or no answer | | | Stays `linking`, tries again |

- Two links asked for at once must not both get 200: the first hash saved wins.
- It is a refusal only if the body has the `error` in this table. Any other 401, 404, 409 or 422, for example from a proxy, counts as no answer.
- **Refused at the first try:** Duress Alarm drops the new key and answers `platewatch_refused`.
- **Refused after an earlier PUT got no answer:** that PUT may have saved the hash. So Duress Alarm first sends the DELETE below with the same key, and drops the key only when that is settled. Until then the state is `unlinking`.
- **Before any DELETE that follows an unanswered PUT,** also when an operator cancels a link that is still `linking`, Duress Alarm waits at least 10 seconds after that PUT timed out. Otherwise the PUT could arrive after the DELETE and leave a hash behind.

### `DELETE /api/duress-link/<council>/<branch>/key`, with the link key

No body. It needs no set-up key. **Where no set-up hash is set on PlateWatch, the PUT answers 404 `not_found` and this DELETE still works with the link key.** So a link made with the AWS commands can always be removed.

| Status | Body | When | Duress Alarm then |
|---|---|---|---|
| 200 | `{ "linked": false }` | The hash is deleted | Deletes its key: `not_linked` |
| 401 | `link_key` | The body says `link_key`: PlateWatch does not hold this key. Already deleted, or replaced | The same. This is what a repeat gets when the first answer was lost |
| 409 | `alarm_open` | A Code 1 joined to a Duress Alarm alarm (`data.duressAlarm`) is still open | Keeps exchanging alarms, asks again later |
| Anything else, or no answer. Also any 404, and a 401 without `link_key` | | | Stays `unlinking`, tries again |

- The check for open Code 1s and the deletion are one step. An exchange at the same moment is settled item by item: each alarm in it comes wholly before the deletion, and then holds it up, or wholly after, and is refused.
- Duress Alarm asks only once its own shared alarms have ended and PlateWatch has been told. The 409 is a second safeguard.
- Nothing else is deleted: PlateWatch keeps its Code 1s and their history. Places are already deleted when a Code 1 closes.
- PlateWatch's own record says when a link was made or removed, without any key or hash.

Errors use the shape the link already has: `{ "error": "<code>", "message": "…" }`.

## When a server cannot be reached

| Away | What happens |
|---|---|
| Platform | Nothing changes in either product: a link stays linked and alarms go on being shared. An unlink already accepted is finished without it. Neither product ever unlinks because the Platform is silent. A licence that ends meanwhile: see the end of this contract |
| Duress Alarm | The Platform shows "not known", never the last state as if it were current. Nothing is queued in the Platform: the operator asks again |
| PlateWatch | A link stays `linking` and an unlink stays `unlinking`, with `problem` set. Duress Alarm keeps trying until it is done. Nothing new is shared meanwhile |

The Platform reads the state from Duress Alarm each time it shows it. So a change made with an AWS command shows there too.

## The AWS commands stay as the backup

| Command | Change |
|---|---|
| Duress Alarm `link-platewatch` | As now. Its link shows as `linked` in the Platform. Refused while `unlinking` |
| Duress Alarm `unlink-platewatch` | New: the same as Unlink, for when the Platform is down |
| Duress Alarm `set-client --platewatch off` | **Fixed:** also turns the client's switch off. Today it stays on, so sharing starts again by itself if the licence comes back |
| PlateWatch `duress-link … --key-sha256` | As now |
| PlateWatch `duress-link … --off` | Refused while a joined Code 1 is open, unless `--now` is added |

**A link made with the AWS commands, like the live one,** carries over as `linked` with its own `linkId`, its key and its sharing switch as they are. Nobody has to link again. It can be unlinked from the Platform like any other.

## What each side proves with tests

**Duress Alarm**
1. Unlink with a shared alarm open: a place and the end still reach PlateWatch, a new alarm does not, and only then are the keys deleted.
2. PlateWatch away at each step, and this server restarted in `linking` and in `unlinking`: it finishes by itself.
3. The answer to the PUT or the DELETE lost: one key, and the right end state. Also a refusal after a lost answer, a cancel straight after one, and a 401 or 404 that did not come from PlateWatch itself. No hash is left behind.
4. Link, unlink, link again: a new key, the switch off.
5. A repeat of an old unlink does not remove a newer link.
6. Two servers at once do each step once.
7. No answer holds an officer number, a name, a place or a key.
8. A link made by the older version carries over, keeps sharing through the update, and can be unlinked from the Platform.
9. A council administrator's sign-in opens nothing in part 1.

**PlateWatch**
1. A second, different hash is refused and the first keeps working. The same hash again is accepted.
2. The set-up key cannot exchange alarms or delete. The link key cannot set a hash.
3. Delete, and `--off` without `--now`, while a joined Code 1 is open is refused, and works after it closes. An ordinary Code 1 does not hold it up.
4. A delete and an exchange at the same moment.
5. All of it with the data still in the public schema, as on the live server, and with a registered context.

**Platform**
1. Signed-out or wrong-site requests reach nothing. The operator's name comes from the session.
2. No answer, `linking` and `unlinking` are shown as they are, never as done.
3. Unlink asks for a reason and a confirmation that says what happens.
4. The Platform key is never in the page, a log or the record of changes.

**Together:** the three real servers, through link, share, unlink with an alarm open, and link again.

## Order of going live

PlateWatch, then Duress Alarm, then the Platform. Each only on the owner's word. Until the keys are set up, nothing changes for anyone.

## What the owner chose

Neither changes the calls above.

1. **What happens when the licence for the link ends.** The Platform holds the date. Recommended by both sides: it reminds the operator before and after the date, and a person presses Unlink. A wrong date then does no harm. If the owner prefers an automatic end, the Platform makes the same Unlink call itself, once it can reach Duress Alarm. Neither product ever holds the date.
2. **A second sign-in step for operators** (an authenticator code). Recommended: yes, before this goes live for a real client, because an operator can turn off a safety link.

**The owner's answers, 2/1/2027:** yes to a reminder, with a person pressing Unlink. Yes to the authenticator code. One operator is enough to unlink.

**Licence end dates, for the Platform (owner, 2/1/2027):** a licence is never switched off until an operator has set an end date for it. The licence holder is then notified 90, 60, 30, 14, 7, 5, 4, 3, 2 and 1 days before. This is the Platform's work and adds nothing to the calls above.

## Answers from the PlateWatch side

1. The delete takes an exclusive lock, checks for an open joined Code 1, then deletes. Each item of an exchange has its own transaction, with a shared lock and a new check of the key.
2. `data.duressAlarm` reaches a Code 1 first raised in PlateWatch one exchange later, about 2 seconds. So Duress Alarm's own count is the first safeguard and the 409 the second.
3. The council and branch in the address stay the same after the move to registered councils (D26). PlateWatch tests both before and after.
