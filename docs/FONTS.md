# Fonts shipped in the APK

| File | Family | Licence | Used for |
|---|---|---|---|
| `res/font/sora_regular.ttf`, `sora_semibold.ttf` | Sora | SIL Open Font License 1.1 | Headlines, numbers, the brand |
| `res/font/ramabhadra.ttf` | Ramabhadra (Silicon Andhra) | SIL Open Font License 1.1 | The day's name in Telugu (ఆదివారం), greetings, festival names on the widget and brief |

Ramabhadra is subset to Telugu (U+0C00-0C7F), basic Latin and a few marks with all
OpenType layout features kept, so conjuncts shape correctly (`pyftsubset`, see the
v0.31.0 release notes). Body Telugu uses the system's Noto Sans Telugu.
