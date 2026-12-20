# Medha v0.24.0 — Saves say what Medha knew

`versionCode 55`, `versionName 0.24.0`. Build on CI and sideload.

Ships on top of v0.23.0, together with Quicksilver's Arrived inbox (hg_ui API
level 10). Each half works without the other: an older agent ignores the new
fields, and an older Medha simply does not send them.

---

## 1. A save carries facts, not judgements

Quicksilver now proposes what each save should become: add these lines to your
Groceries list, remind you on Saturday, link this to your Hampi note. It can
only do that well with what it can see, and some of what matters is visible
only on the phone.

A saved line now records two things the brief already knew about it:

| Field | From | Example |
|---|---|---|
| `kind` | the brief row's kind, set from the app and Android's notification category | `event`, `bill` |
| `link` | the row's tap target, already filtered to http(s) | `https://wa.me/…` |

and `GET /saved` adds two worked out from the text when it is served:

| Field | What | Limit |
|---|---|---|
| `links` | http(s) links in the text, in order, no repeats, trailing punctuation trimmed | 5 |
| `lines` | non-blank lines, so the inbox can suggest a checklist without re-parsing | |

What the save **becomes** is still decided in Quicksilver, against notes Medha
has never seen. None of these fields enters the fingerprint, so a save keeps
its identity whatever is sent with it, and a re-delivered save still lands on
the row it already made.

An unknown kind or an unsafe link (`intent:`, `javascript:`) is dropped, not
stored. `SavePolicyTest` asserts this, and a mutation that stores the raw link
was caught.

## 2. Schema 7

Two nullable columns on `saves`, `kind` and `link`. Additive: a v6 database is
altered in place; a database older than v6 gets the table with them already.
Nothing is dropped.

## 3. Removed

`MemoryRepository.appendMessage` (superseded by the atomic `appendTurn`) and
`MedhaDatabase.kvDeleteByClient` (never called: revoking a client keeps its
namespace's data by design, as the revoke dialog says).

---

## 4. Quicksilver, same release (not part of this APK)

- **Arrived** replaces "Saved from Medha". Each card leads with the agent's
  proposal as one button that says what it will do, with the reason under it.
  New choices: add to an existing note, or save linked to one.
- **Texts beyond bills.** Train, flight, bus, hotel and show bookings,
  appointments and deliveries from businesses become reminders when every
  detail is recognised, listed under **Done for you** with Undo. Texts from
  people are only ever proposed. "Delivered" and "cancelled" settle what they
  refer to. One Undo makes that sender and kind ask next time; three
  rejections mute a sender. Message text is kept at most 14 days while
  waiting, and cleared a day after a decision.
- **At rest, the agent writes 84% less**: 16 commits a minute down to 2.6.
- **In the background, the app stops polling** and backs off reconnects.

## 5. Verification

```
tools/tests/run.sh          all Kotlin suites and checkers green, exit 0
SavePolicyTest              85 checks (+10)
```

**Not verified on a device.** Nothing Android renders in this environment.
