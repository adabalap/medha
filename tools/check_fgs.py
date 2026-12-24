#!/usr/bin/env python3
"""Every startForeground() call handles Android's background refusal.

On Android 12+ a foreground service (re)created while the app is in the
background -- e.g. the system reviving a START_STICKY service when the process
wakes for a widget or an alarm -- may not call startForeground(): it throws
ForegroundServiceStartNotAllowedException, which crashed Medha (21 Dec,
InferenceService.onCreate). Each call must sit in a try whose catch names that
exception, so the service can stand down instead of crashing the app.
"""
import pathlib, re, sys

ROOT = pathlib.Path(__file__).resolve().parent.parent

def unguarded(text):
    bad = []
    for m in re.finditer(r"\bstartForeground\(", text):
        before = text[max(0, m.start() - 400):m.start()]
        after = text[m.end():m.end() + 900]
        if not ("try" in before.split("}")[-1] or re.search(r"\btry\s*\{[^}]*$", before)) \
                or "ForegroundServiceStartNotAllowedException" not in after:
            bad.append(text.count("\n", 0, m.start()) + 1)
    return bad

def main():
    n = 0
    for f in sorted((ROOT / "app/src/main/java").rglob("*.kt")):
        for line in unguarded(f.read_text(encoding="utf-8")):
            print(f"{f.relative_to(ROOT)}:{line}: startForeground() without a catch for "
                  "ForegroundServiceStartNotAllowedException"); n += 1
    # Probe: the 0.33.0 call must be caught.
    assert unguarded('override fun onCreate() {\n    startForeground(1, n)\n}\n'), "check missed a bare call"
    print(f"fgs: every startForeground() handles the background refusal ({n} problem(s))")
    return 1 if n else 0

if __name__ == "__main__":
    sys.exit(main())
