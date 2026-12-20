# Medha v0.27.1 — theme the widget from the widget

`versionCode 61`, `versionName 0.27.1`. **Installs over v0.27.0 and keeps
your data** (same signing key from v0.27.0 on): no uninstall, no new token.

- **Customise on the widget itself.** Long-press the brief widget and tap
  the pencil (Android 12+): a picker shows each theme as a swatch of its real
  colours. Still also in Medha → Settings → Brief → Widget theme. On Android
  8.1–11 the picker opens once when a widget is placed; closing it keeps the
  widget.
- One picker (`notify/WidgetThemePicker.kt`) serves both doors.

Pair with hg_agent from the same day, which fixes the empty brief after a
reinstall (it now checks that Medha still holds the brief instead of
trusting its own "already posted" note for up to six hours).
