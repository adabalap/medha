# Medha v0.29.0 — the brief, told as a sentence

`versionCode 63`, `versionName 0.29.0`. **Installs over v0.28.0 and keeps
your data.** No agent change needed.

## What changes

- **The widget leads with one headline** that answers "do I have to do
  anything now?", and one sentence of what follows:
  *Not up to date* · *1 bill is overdue* · *Dentist in 25 min* · *Free until
  4 PM* · *3 things for today* · *Clear for today* (and what is tomorrow) ·
  *Clear evening* · *No updates yet*. Below it, the next thing as a pill with
  its time and a Done check, and "+3" for the rest. The 4x4 adds five rows
  and a footer ("+2 more · 3 to review").
- **Daylight**, the new default palette: a soft wash that follows the time
  of day — peach in the morning, sky in the afternoon, lavender in the
  evening, deep indigo at night — changing at 5 AM, noon, 5 PM and 9 PM.
  Every palette's headline, sentence, accent and warning colour is checked
  for contrast (`WidgetLookTest`, 106 checks).
- **The brief screen opens with the same headline and sentence**, in large
  type over the same Daylight wash (light mode), then the day's ring, then
  groups that each start with a sentence: "Needs you now.", "Today, 2
  things.", "This week, 1 thing.", "Waiting on Ravi.", "3 things to review
  from Quicksilver."
- **Warmer wording from Medha's own model, when idle.** The words come from
  fixed rules (instant, offline, always right). When the model is loaded and
  nothing else is using it — at most once every 10 minutes, one short
  generation — Medha asks it to say the same thing more warmly, and shows
  that version only if every number, time, AM/PM, amount and name survived
  and nothing was added (`WordingGuard`, 17 checks). Headlines that count
  minutes are never reworded.

## Engineering notes

- `BriefStory` (pure; 31 checks) builds the headline, sentence and group
  leads. A timed item whose time has passed counts as late, even today.
- `ROWS_4X2` is now 1 and `ROWS_4X4` 6: the headline carries the summary.
- The widget redraws each minute only while the headline counts minutes,
  at the next Daylight phase, and when an item comes within the hour.
- Removed with the previous design: the status chip, hero card, day strip
  (`WidgetStrip`), band headers and their strings.
