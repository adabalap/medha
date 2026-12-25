# Medha v0.34.0 — the current LiteRT-LM, and streams that stream

## The library
`litertlm-android` 0.13.1 → 0.21.0. Six months of fixes to the engine under chat,
photos and voice, and the first version line that can also make embeddings (used
from v0.35.0). Models already on the phone are used as they are; the first start
rebuilds its cache and takes longer.

Since 0.20.0 the library is compiled for Java 25, which the D8 inside AGP 8.7.3
cannot read, so the build now puts R8/D8 8.13.25 on its classpath
(`build.gradle.kts`). It changes how the APK is made, not what is in it.

## Three things that never worked, and now do
Medha looked for `sendMessageAsync(String)` by reflection. No version of the
library has it: the method takes a second argument with a Kotlin default, which
reflection doesn't see. Nothing failed; every stream quietly waited for the whole
answer and sent it in one piece. So, up to v0.33.1:

- **Streaming didn't stream.** `/generate/stream` and `stream: true` now deliver
  words as they are made.
- **`max_tokens` didn't stop the model.** A request for 300 tokens computed the
  whole answer. The library now takes the limit itself, and streams honour it too
  (`finish_reason: "length"`).
- **Leaving didn't stop it either.** A closed connection now cancels the work, so
  the next request doesn't wait for an answer nobody reads.

An error in the middle of an answer is now an error, not a shorter answer.

**For clients:** answers can now really be cut off at `max_tokens`. Telugu takes
over twice the tokens of English. Quicksilver 1.9.1 allows for that: update it first.

## Checked
`tools/tests/EngineStreamTest` runs the real `LlmEngine.kt` against a stand-in
library that delivers words one at a time: 20 checks, 7 of which v0.33.1 fails.
Compiled against the library's own source at v0.21.0 as well.

**Not checked here:** anything on a phone. After installing, run
`hg_agent medha-check` (text, limit, photos, voice, Telugu).
