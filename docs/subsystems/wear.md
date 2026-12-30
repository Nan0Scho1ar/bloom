---
covers:
  - app/src/wear/
  - wear/
reviewed-at: c344b754
---

# Wear OS companion

How the agenda reaches a watch, how a tap on the wrist writes to the vault, and why the watch app is a separate Gradle build.

- [Overview](#overview)
- [Why two builds](#why-two-builds)
- [The wire contract](#the-wire-contract)
- [Phone to watch](#phone-to-watch)
- [Watch to phone](#watch-to-phone)
- [The widget](#the-widget)
- [Invariants](#invariants)
- [Pitfalls](#pitfalls)
- [Building and installing](#building-and-installing)
- [Related](#related)

## Overview

Opt-in, and off by default: without `bloom.wear=true` in `local.properties` there is no extra build type, no Play Services on the classpath, and no change to any existing variant or task name. What CI and F-Droid build is untouched.

The phone remains the only process that ever opens a `.org` file. The watch is a render surface and a remote control: it holds a cached projection of the agenda and asks the phone to perform writes.

```
Watch (wear/)                       Phone (:app, `wear` build type)        Vault
┌──────────────────┐               ┌──────────────────────────┐          ┌───────┐
│ AgendaWidget     │ ◀─ DataClient ┤ WearAgendaPusher         │ ◀─ Room ─┤ .org  │
│ WearAgendaStore  │   /bloom/agenda│ WearAgendaSync (observer)│   index  │ files │
│                  │               │                          │          │       │
│ MarkDoneReceiver ├─ MessageClient▶ WearBridgeService ─ withWriteLock ──▶        │
└──────────────────┘ /bloom/action/…└──────────────────────────┘          └───────┘
```

## Why two builds

`wear/` is its own Gradle build, not a module of the root one.

The Wear OS 7 widget stack (`androidx.glance.wear` + Remote Compose) is alpha and pulls Compose 1.12, which requires AGP 9.1.0, which requires Gradle 9.3.1, and compiles against SDK 37. `:app` is pinned to AGP 9.0.1 / Gradle 9.1.0 / `compileSdk 36` so its release APK keeps matching upstream CI and F-Droid's reproducible build. Separating the builds lets the watch app move on its own schedule and keeps that pin intact.

The two share one version catalog (`wear/settings.gradle.kts` reads the root `gradle/libs.versions.toml`, with `agpWear` as its own key) and no Kotlin at all. Their only coupling is the message schema.

The phone half lives in a **build type**, `wear`, rather than a product flavor. A flavor renames every variant — `testDebugUnitTest` becomes `testFossDebugUnitTest` — which would churn ~90 references across CI, scripts and docs, and conflict with upstream on every merge. A build type is purely additive: `debug` and `release` keep their names and their tasks, and `src/wear/` (Kotlin plus a partial `AndroidManifest.xml` that AGP merges) exists only in that variant.

## The wire contract

`WearProtocol.kt` is **duplicated verbatim** in both builds, because separate builds cannot share a module. `WearProtocolInSyncTest` (phone, `testDebugUnitTest`) fails if the copies drift — drift here is an invisible runtime failure, not a compile error: the watch simply shows nothing, or a mark-done quietly does nothing.

| Path | Direction | Payload |
|---|---|---|
| `/bloom/agenda` | phone → watch (`DataClient`) | version, `generatedAt`, truncated flag, up to `MAX_ROWS` rows |
| `/bloom/request/agenda` | watch → phone (`MessageClient`) | the `generatedAt` the watch already holds |
| `/bloom/action/mark-done` | watch → phone (`MessageClient`) | the five fields `markLedgerRowDone` takes |

Keys are single characters because Data Layer items are size-capped and every byte is multiplied by the row count. `""` is the null sentinel, since `DataMap` has no nullable `putString` — `decodeRow` maps it back, and a row that gained a phantom empty keyword would send the phone's repeater branch down the wrong path.

A payload whose `version` is not understood is ignored rather than half-rendered: the two APKs install independently, so the watch will lag the phone at some point.

## Phone to watch

`WearAgendaPusher` builds the projection with **`LedgerBuckets`**, the same bucketing the Agenda widget uses, so the wrist shows exactly what the phone shows for the same vault — including that a past SCHEDULED with no missed deadline is *carried over* under today rather than appearing in Overdue. The window is 7 days, deliberately shorter than the phone widget's: a watch face shows a handful of rows and each costs Data Layer bytes.

Labels are resolved on the phone (`UiText.resolve`), because the phone has the locale, the string resources and the settings. The watch only draws.

`WearAgendaSync` observes `IndexDao.notesChanged()` and pushes on any index change, so an edit on the phone, a Syncthing pull, a reminder completing something, or the phone's own Agenda widget all reach the wrist without it being looked at. It is started by a `ContentProvider` declared in the `wear` manifest — a startup hook, the trick androidx.startup uses — because `GroveApplication` lives in :app's *main* source set and cannot reference build-type-only code. Providers are created before `Application.onCreate`, hence posting to the main `Handler`.

Two guards keep an idle phone quiet:

- **Content signature.** A push is skipped when the rows are unchanged, so an edit that does not affect what the watch shows costs nothing.
- **`generatedAt`.** A request reports what the watch already holds; `pushIfBehind` answers only when that differs from what was last sent.

## Watch to phone

A tap runs `MarkDoneReceiver` (a widget is drawn outside the app's process, so the tap arrives as a `PendingIntent` broadcast) which sends the row to the phone. `WearBridgeService`, a `WearableListenerService` so a tap wakes a dead process, calls **`markLedgerRowDone`** — the same function the Agenda widget's checkbox calls.

That is the whole reason there is no new vault write path: the watch inherits the write lock, the `relocateHeadline` lookup, repeater and auto-archive semantics, and the race coverage in `testing/race/` for free. No `WritePathRegistry` entry is needed because no new writer exists.

The watch does **not** grey the row out optimistically. The phone may legitimately decide the write is a no-op — the heading moved, it was already done, a repeater advanced instead of completing — and a wrist claiming "done" over a vault that still has the task open is a worse failure than a redraw half a second later.

## The widget

A single `GlanceWearWidgetService` declaring **both** the widget and tile intent filters: it renders as a Wear OS 7 widget where the device supports partial-height containers, and as a full-screen tile on Wear OS 4–6 and on Wear OS 7 devices without that support. Tile-compatibility mode needs the `tiles_schema_major_version` / `minor_version` metadata (1 / 600 = renderer 1.6), below which the system ignores the service rather than listing something it cannot draw.

The row count is measured from `WearWidgetParams.heightDp`, not fixed. The surface does not scroll, so a fixed count silently clips and drops rows off-screen; anything that does not fit is summarised by "+N more".

## Invariants

- The watch never opens a `.org` file. Every write goes through the phone under `Vault.withWriteLock`.
- `WearProtocol.kt` is byte-identical in both builds.
- The watch's store is a cache, never a source of truth; it is safe to delete.
- Nothing in `src/wear/` is referenced from :app's main sources.
- With the flag off, `:app`'s build output is unchanged.

## Pitfalls

- **Package name and signing key must match** between the two APKs, or the Data Layer silently never pairs — no error, just a widget that waits forever. `debug` carries `.debug` on both sides for the same reason.
- **Request/push live-lock.** A push redraws the widget, the redraw composes it, composing requests the agenda. Answering every request unconditionally pushes about once a second, forever. The `generatedAt` check is what breaks it.
- **`app.widgetNotes` is a `SharedFlow(replay = 1)`.** `first()` returns the cache, which right after a mark-done still predates the reindex — the watch is sent the row it just completed, and the `generatedAt` dedupe then holds it there permanently. The pusher reads the index directly instead.
- **The observer only runs while the phone's app process is alive.** Android may kill it; changes then queue until something revives the process. Making that fully robust would need a foreground service or periodic work, which is a battery trade-off, not an oversight.
- **Play Services is proprietary.** The `wear` build type and the watch APK both carry it. Never ship either down an F-Droid-facing path; plain `assembleRelease` stays clean.

## Building and installing

```bash
# once: opt in
echo 'bloom.wear=true' >> local.properties

source ~/.android/bloom-signing.env          # same key for both halves
./gradlew :app:assembleWear                  # phone
cd wear && ./gradlew :widget:assembleRelease # watch
```

Install the phone APK on the phone and the watch APK on the watch. Both must be the same build type (`wear` + `release`, or `debug` + `debug`) so their application IDs match.

Emulator testing needs a paired phone+watch pair: Android Studio's Device Manager → **Pair Wearable**. The AVDs must have `PlayStore.enabled=yes` in `config.ini`, which `avdmanager` does not set and only Studio's wizard writes; without it the assistant refuses with "Wear pairing requires Google Play".

## Related

- [Home-screen widgets](widgets.md) — `LedgerBuckets`, and the mark-done write the watch reuses.
- [Storage](storage.md) — the write lock every vault write takes.
- [Indexing](indexing.md) — `relocateHeadline`, and acting on an index row.
