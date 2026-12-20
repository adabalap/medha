# Medha v0.30.0 — one rule, the day line, rows with room

## One rule for every surface
The headline, the day line, the brief's groups and the widget rows now sort
every item with the same function (`BriefStory.groupOf`). Before, three
surfaces disagreed about the same items:
- the orbit ring called a bill due "today" overdue at 2 AM (bills arrive as
  midnight, and the ring compared elapsed time) while its row said "today";
- the headline counted an undated follow-up "for today" while the list put
  it under "Whenever you have a minute".

`DayLineTest` checks 400 random mixes of items and times: the line, the groups
and the headline agree every time. Three mutation probes (the ring's old rule,
undated counted as today, the single item counted instead of named) are caught.

## The day line (replaces the orbit ring)
Today as a thread from midnight to midnight, on the brief screen and on every
widget size, drawn by one painter (`ui/DayLinePainter`):
- the quicksilver bead is now (the agent's name, పాదరసం, is mercury);
- the part of today already lived is the palette's accent;
- timed items still due today are beads at their time;
- overdue pools at the left end, in the hot colour, with the count;
- today's untimed items are a ringed count at the right end;
- 6 AM, noon and 6 PM are dots, labelled on the brief screen and the 4x4.
Screen readers get it in words ("Today, now 2:26 AM. 1 more today with no set
time."). On the widget it fills the gap between the sentence and the next
thing; the widget redraws every half hour so the bead moves (a non-waking
alarm: a sleeping phone is never woken for it).

## Headlines
- One thing today is named, not counted: "Tpplay ₹500 due today".
- Undated things are "whenever you have a minute", never "for today".
- Review reads "Found 5 possible tasks. Keep the real ones." instead of
  naming the app.

## Rows
- The title gets the width (it was ~170dp, so "Apply for Sriram Naga…" said
  nothing). Time and source moved under the detail.
- Found-in-your-notes rows get two plain buttons, Keep and Not a task.
- Marks say what they measure: "open 32d", "new"; no mark when Medha only
  knows when the app last posted.
- New kind `nudge` (hourglass, ochre): a follow-up gone quiet, never red.

## Removed
`OrbitGeometry`, `OrbitRingView`, `OrbitGeometryTest`, the `pill_*` drawables
and `BriefIcons.pill`, the orbit strings.
