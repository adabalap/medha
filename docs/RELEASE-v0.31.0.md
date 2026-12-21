# Medha v0.31.0 — the Hg brief: thermometer, almanac, moods

## The widget, drawn by Medha
The brief widget is now one picture Medha draws (ui/HgPainter), with invisible
tap targets laid over it at the same positions (notify/HgFace →
tools/gen_widget_layouts.py), so it can use our own type, Telugu display type
and the thermometer, and look like nothing else on the home screen.

- After the weather widget beside it: the almanac on the left — the **Hg
  thermometer**, పాదరసం Hg, the day's name in Telugu, a big count ("2 today"),
  the festival or the tithi — and the list on the right: 3 rows on the 4x2,
  7 on the 4x4 (beside a full-height thermometer, with the moon and the sun),
  1 on the 2x2. Each row says when ("today", "11 AM", "late · yesterday",
  "since 25 Nov", "waiting on Ravi") and has its Done target over its tick.
- The thermometer: mercury rises from the bulb (5 AM) to the top (11 PM) as
  the day goes on; marks on the glass are today's timed things (hollow once
  over); the mercury **runs red when something is late**.
- Redraws every half hour (non-waking alarms), at each mood phase, when a
  timed thing comes, and at midnight.

## The almanac, offline
notify/Almanac.kt: sunrise and sunset, the tithi and when it ends, the moon,
the Telugu lunar month and festivals (Mukkoti Ekadashi, Bhogi/Sankranti/Kanuma,
Ugadi, Sri Rama Navami, Vinayaka Chavithi, Vijayadashami, Deepavali) by their
own rules. AlmanacTest: within 1.3 min of PyEphem on sun times, 1.1 min on
tithi ends, and every festival on its Drik Panchang date.

## Moods
Almanac (default), Sky, Kolam, Quicksilver, Wallpaper — each with dawn, day,
dusk and night ("Changes with the day", on by default). Every colour checked
at 4.5:1 / 3:1 against every stop of its gradient and its cards (Sky and
Quicksilver deepened from the prototype to pass). Old palette choices map
across (Daylight → Almanac). Pick from the widget's Customise, Settings, or
the foot of the brief.

## The brief screen
After the weather app: the day in Telugu, the big count, sunrise/sunset and
the festival beside a tall thermometer whose mercury rises when you open it;
a summary card (greeting, headline, today hour by hour); "Don't let this
slide / Don't miss / Do this first / Start here" with Done, Not now and Open
note; About today (the moon, the tithi or festival and why it matters, the
sun's arc); the groups; found tasks as a deck you flick (Keep / Not a task);
the mood swatches. Done folds the row away and the headline rewrites; in
Kolam, each thing done draws a petal of the day's muggu. Reduced motion makes
all of it instant.

## Rules
A meeting whose time has gone is past ("earlier · 11 AM"), never late, and
never offered as "next". Only bills and tasks run late.

## Removed
The orbit/day-line painter, the generated palette panels, the pill and day
line drawables, the v0.29 palettes (Daylight, Midnight, Bubblegum, Matcha,
Sunset, Chrome).

Fonts: Ramabhadra (OFL) for Telugu display; see docs/FONTS.md.

## v0.31.1
- The Hg thermometer is one piece of glass: a rounded top, the tube flaring
  smoothly into the bulb, about 25% thicker, with bright silver mercury
  centred in it (deeper silver on light paper) and a rounded meniscus; red
  when something is late. Notches on the glass; the time sits in a pill
  beside the mercury and never leaves the screen (it was cut off).
- The brief screen has no top bar: back closes it, it refreshes itself each
  minute while open, and "Clear everything" moved to the foot (still confirmed).
- The 2x2's row starts at 46dp, clear of the larger bulb.

## v0.31.2
- Violet mercury: deep violet on light paper, lavender on dark, red when late.
  The light/dark choice now follows the mood's own flag (the pale silver came
  from misjudging the paper).
- Every mood has a coloured highlight for "today" / "since…": Quicksilver's was
  white (now mint) and Sky's was near-white (now gold). WidgetLookTest checks
  that the accent is a colour apart from the text on every mood and phase.
- The widget's count says what it counts: "2 things / today", "3 things / open".
- పాదరసం | Hg, with a light rule between the two names.
- About today: ‹ › step a day (a month back, a year ahead); the heading names
  the day and taps back to today; "Next festival: …" jumps to it.

## v0.31.3
- Fixed: the widget looked washed out and the mercury faint. The painter
  shares one Paint, and a Paint's alpha also fades its gradient; the panel
  and the mercury drew at whatever alpha the last fill left (the faint glass,
  the time pill). Gradients now go through `shade()`, which sets the opacity;
  run.sh fails on any raw gradient fill on the shared paint (with a probe).
- Mercury colours live in WidgetLook (deep violet on light paper, bright
  lavender-white on dark and coloured paper, red when late) behind a dark
  backing in the glass; WidgetLookTest requires 3 of 5 stops at 3:1 on every
  mood, phase and state.
- Widget background: Solid (default), Soft, See-through, on the brief screen
  under the moods. Each mood goes only as see-through as keeps its text 4.5:1
  over a white, black or grey wallpaper (Almanac to 60%, Sky nearly solid),
  computed from the theme's colours and tested on every mood and level.

## v0.32.0
- Thermometer: the long light streak down the tube is gone (it read as a
  second gauge); a small glint on the bulb keeps the glass looking like glass.
- Widget rows end in what the row IS, not a ✔ (which read as "already done"):
  an empty box for a task you can finish, ₹ for a bill, a calendar for a
  dated reminder, a clock for a meeting, a person for waiting on someone, an
  hourglass for a nudge. Only a task, a bill or a reminder whose app collects
  verbs completes from the widget; every other mark opens the item. The ₹ and
  the person are shared with the brief screen.
- Undo: a widget tick is held 6 seconds (the row reads "Done", the mark
  "Undo") before it is sent; notification buttons stay immediate.
- After 9 PM the count is tomorrow's ("2 things / tomorrow"); from 6 PM the
  day before a festival the almanac line says "రేపు <festival>".
- When the brief's app has gone quiet, the widget says "as of 2:10 PM".
- From sunset the brief screen closes the day: "3 done today · 2 carry to tomorrow".
- Fixed: the reworded summary "Evening Tasks / Review your records and avail 6
  things…" passed the fact check. WordingGuard now refuses a title fused into
  a count, and a clear day's headline must stay clear. The sentence was also
  never given the mood's colour (dark on purple); run.sh now fails on any
  brief-screen text view without one.

## v0.32.1
- Rahu kalam removed (About today line, thermometer band and the calculation).

## v0.33.0
- No icons, no ticks. Each row starts with a bead: a drop of the thermometer's
  mercury. Solid: yours to do. Red: late. A ring: not your move (waiting on
  someone, or a decision). Same bead on the widget and the brief screen; titles
  get the width the icons and ticks took.
- The widget opens items; nothing is ticked off from the home screen.
- On the brief screen, swipe a row right when it's done: it slides away and a
  Snackbar offers Undo for 6 seconds before anything is sent. Hold a row for
  Done, Snooze, Not a task. TalkBack has a "Done" action. Until the first
  Done, one quiet line says how.
- "See-through" no longer wraps and gets cut: the three background choices
  stay on one line and shrink to fit.
- Removed with the icons: the kind tiles and their colours, the tick drawable,
  the widget's tick targets, the waiting icon.

## v0.33.1
- Fixed a crash: "Unable to create service InferenceService" /
  ForegroundServiceStartNotAllowedException. Android 12+ refuses to let a
  service go foreground when the system revives it while Medha is in the
  background (e.g. the process woke for a widget redraw) and Medha isn't
  exempt from battery optimisation. The server now stands down without a
  crash and posts "Medha stopped in the background" with Start Medha (opens
  the app and starts it, which is always allowed) and Battery settings.
- tools/check_fgs.py (CI): every startForeground() must handle that refusal.
