# Medha v0.24.1 — The phone sleeps while Medha waits

`versionCode 56`, `versionName 0.24.1`. Build on CI and sideload over v0.24.0;
nothing else changes, and no data is touched.

## The wake lock is held only while the model works

Medha took a partial wake lock when its service started and held it for up to
12 hours, busy or idle. While it ran, which is all day, the CPU was never
allowed to sleep, with the screen off and nothing to do.

Now a small reference-counted gate (`sched/WakeGate.kt`) switches the same lock
on only while:

- a request holds the engine: from the moment the scheduler hands it over
  until the answer is finished (or a streamed answer's permit is closed), and
- a model is loading.

Waiting in the queue, or for the phone to cool down or charge before batch
work, holds nothing: waiting needs no CPU. A long answer with the screen off
still runs to the end, because the lock is on for exactly that stretch. Each
switch-on also carries a 30-minute cap (`WakeGate.SAFETY_CAP_MS`), so a native
call that never returns cannot keep the phone awake all night.

What keeps Medha reachable is unchanged: the foreground service and its
notification. A request from Quicksilver arrives while the phone is awake
(the agent, or you, woke it), and Medha takes the lock for as long as it works.

## Tests

- `tools/tests/WakeGateTest.kt` (13 checks, pure Kotlin, against the real
  file): on at the first holder, off at the last, extra releases ignored,
  released when the block throws, strict on/off alternation under 8 threads.
- `InferenceSchedulerConcurrencyTest` (Gradle unit tests, 5 new): held while a
  request runs and released after, released on throw, not held by a queued or
  rejected request, a streaming permit holds it until closed.
