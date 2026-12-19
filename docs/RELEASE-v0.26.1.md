# Medha v0.26.1 — notifications that come back

`versionCode 59`, `versionName 0.26.1`. Sideload over v0.26.0; no data changes.
Pair with hg_agent from the same day.

## The bug

Quicksilver remembered every notification it had posted and did not post the
same one twice. Android removes notifications without telling the app that
posted them — on a reboot, a force-stop, an update — so after any of those a
bill due today stayed on the widget (which Medha stores) but never came back
to the shade.

## The fix

- **`GET /notify/active?ids=…`** answers, for a client's own ids, which are
  `showing`, `swiped` by the user, or `gone`. Capability `notifyActive`.
- Each client notification now carries a delete intent
  (`notify/NotifySwipeReceiver`), so Medha can tell a swipe from a drop. Up
  to 200 swipes are remembered; a fresh post or a cancel of the id clears its
  record.
- hg_agent asks before skipping, re-posts what is gone and leaves what you
  swiped alone. Against an older Medha it behaves exactly as before.
- `hg brief-check` prints what is on the phone right now.

## Checked

- `notify/NotifyLedger.kt`, pure Kotlin; `tools/tests/NotifyLedgerTest.kt`
  (14 checks, mutation-probed).
- hg_agent `brief_test.py`: reboot, swipe, older Medha, and no-call-when-idle
  cases (91 checks, probed both ways).
