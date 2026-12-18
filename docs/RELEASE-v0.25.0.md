# Medha v0.25.0 — Mission control brief

`versionCode 57`, `versionName 0.25.0`. Build on CI and sideload over v0.24.1;
no data changes.

## What changes on screen

- **The orbit ring.** The brief opens on today as a 24-hour circle: midnight
  at the top, the day running clockwise, the part already lived drawn as an
  arc up to a "now" marker. What is still due today sits on the ring at its
  time; what is overdue sits outside it in the overdue colour; the middle
  says how many are left today; later and undated items are counted under
  it. The marks settle onto the ring once when the brief opens (about a
  third of a second, off when the system's animations are off); nothing
  moves after that. Screen readers hear one sentence: "Today: 3 still due,
  1 overdue, 2 later or undated".
- **Night palette** (dark mode): night #0F1230, panel #181C44, orbit violet
  #8B7BFF, saffron #FF9F43 only for what needs action, ion teal #3DD9C5 for
  done. The widgets take it too, through `values-night`.
- **Its own surfaces.** The brief no longer takes its colours from the
  wallpaper (dynamic colour); light and dark still follow the system setting.
- **Sora** for the brief's headline and the ring's numbers (static Regular
  and SemiBold cut from Google's variable font, SIL OFL, licence in
  `assets/SORA_OFL.txt`). Telugu falls back to the system's Noto.

## How it is checked

- `notify/OrbitGeometry.kt` holds all the placement rules, pure Kotlin:
  `tools/tests/OrbitGeometryTest.kt` (17 checks) runs against the real file —
  midnight at the top, the phone's own day rather than UTC's, overdue outside
  at the hour it was due, today on the ring, later and undated counted,
  clashing marks spaced apart in order, each orbit spaced on its own.
- `ui/OrbitRingView.kt` only draws what that returns.
- Not seen on a device from here: nothing renders Android in the environment
  this was built in. The look is for you to judge on the phone.

## Next

The ring in the home-screen widget (drawn to a bitmap) and the main screen's
"core" readout, once the brief has been seen on the phone.
