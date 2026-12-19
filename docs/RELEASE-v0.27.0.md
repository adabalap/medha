# Medha v0.27.0 — the brief comes back, and the widget gets themes

`versionCode 60`, `versionName 0.27.0`.

## Read this before installing

**Every earlier CI build was signed with a different key.** CI had no release
key, so it built only the debug APK, and each run's machine generated a fresh
debug key. Android refuses an update signed by a different key, so every
sideload this month needed an uninstall first — and an uninstall wipes
Medha's data: every client's token, the stored brief, notification
permission. hg_agent then got "401: token unknown", nothing reached the
brief, and the log line saying so was easy to miss.

From this build on, every APK is signed with one committed debug key
(`app/medha-debug.keystore`), so updates install in place and keep data.
**This one install still needs the uninstall** (the key changes one last
time). After it:

1. Open Medha, load the model, allow notifications.
2. Settings → Copy API token for the agent's client (or pair a new client
   with the `notify` capability).
3. Put it in `~/.quicksilver/config.quicksilver.json` as `medha_token`, and
   restart hg_agent. The brief fills within a minute.

## The widget, rebuilt (bento)

- **Hero tile**: the 24-hour orbit ring and the day's one number in Sora,
  drawn as a bitmap (a widget's own text cannot use an app font).
- **Status line**, worst news first: "1 overdue, knock it out ⚡", "3 left
  today, you got this", "today's clear ✨ 4 coming up", "all clear. go touch
  grass 🌿".
- **Bubbles**: each item is its own rounded block with a bright sticker for
  its kind and a time chip. Overdue chips are the theme's hot colour, solid;
  nothing else is.
- **Five themes** (Settings → Widget theme): Midnight 🌌, Bubblegum 🫧,
  Matcha 🍵, Sunset 🌅, Chrome 🪩. Every theme's titles, second lines,
  chips and stickers are checked for WCAG contrast by `WidgetLookTest`
  (66 checks), which caught and fixed five unreadable pairs while designing.

## Built and checked

- Palettes live once, in `notify/WidgetLook.kt`; `tools/gen_widget_layouts.py`
  writes the three layouts and the five panel gradients from it.
- `check_widget_layouts.py`, `check_widget_wiring.py` and every checker pass;
  all pure-Kotlin suites pass.
