# Medha v0.28.0 — a brief you can trust, and act on

`versionCode 62`, `versionName 0.28.0`. **Installs over v0.27.x and keeps
your data.** Pair with hg_agent from the same day (`qs-deploy`).

## What changes for you

- **The widget, redesigned.** A status chip ("2 overdue", "3 today", "All
  clear"); a card for the one thing to do next, labelled Overdue / Next /
  Coming up / When you have a minute, with a Done check; a slim strip of
  today with a dot for each item and a marker for now; compact rows, each
  with a coloured dot for its kind, its time and its own Done check; on the
  4x4, a footer with what is not on screen ("+2 more · 3 to review").
- **It never says "all clear" when it does not know.** If Quicksilver stops
  checking in, the chip says *Not up to date* and the card says when it last
  heard. "All clear" appears only when the app recently confirmed it.
- **Done, Snooze, Not a task.** On notifications (Done / Snooze buttons), on
  widget rows (the check), and on the brief screen (the check, or long-press
  for Snooze later today / tomorrow / the weekend, or Not a task). They go
  back to Quicksilver, which finishes or moves the item where it lives; the
  item disappears here at once.
- **Notifications arrive at their time.** 30 minutes before a timed item,
  09:00 on the day for dates and bills, held by Medha even if Quicksilver is
  asleep. They now make a sound, because each one is the reminder itself.
- **To review.** Undated tasks Quicksilver's model found in a note wait on
  the brief screen under *To review* with Accept / Not a task. They never
  reach the widget or a notification until you accept them.
- **Waiting on others.** Tasks waiting on someone get their own group on the
  brief screen.
- **New default palette: Wallpaper.** Takes its colours from your wallpaper
  on Android 12+ (lavender before that). The five others remain (long-press
  the widget, pencil).

## For clients (API)

- `POST /widget/heartbeat {everySeconds}` — beat; silent 3x and the brief is
  stale. A brief PUT refreshes an existing beat but never starts one.
- `POST /notify` takes `at` (epoch ms; held and shown then, `{scheduled:
  true}`), `itemId` (adds Done / Snooze) and `dueAt`. `/notify/active` lists
  `scheduled`; a notification your tap took down reports as `swiped`.
- `GET /brief/actions` / `POST /brief/actions/ack?through=` — the person's
  verbs on your items. Apply, post your new brief, then ack.
- Obligations take `waitingOn`.

## Engineering notes

- Pure logic with tests: `BriefLiveness`, `AlertPlan`, `BriefVerbs`
  (`BriefLifecycleTest`, 34 checks), `WidgetLook` (`WidgetLookTest`, 84:
  every palette's text, accents, hot colour and kind dots hold WCAG
  contrast; it caught seven failing pairs while designing).
- Database v8, additive: `alerts`, `brief_actions`.
- **No new permissions** (still six; `docs/PLAY-PROTECT.md`). Alerts use an
  inexact alarm allowed while idle; Medha's server does not start at boot,
  so the alarm is re-armed on the first heartbeat after it does.
