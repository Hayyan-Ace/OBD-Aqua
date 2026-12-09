# OBD-Aqua

A personal, sideloaded Android app that reads live data from a **2013 Toyota Aqua (NHP10, 1NZ-FXE hybrid)** through a cheap **ELM327 v2.1 Bluetooth Classic clone**. It learns what normal looks like for this car and alerts on abnormal behaviour. It is not for the Play Store.

- **Full spec:** Claude Doc "Aqua OBD — Android App Spec": https://claude.ai/artifact/Fcqcm8Y6Vvgea3SNxN9KHj. Read it with the Claude Docs tools, not a web fetch. When reading the raw XML, extract `<![CDATA[...]]>` blocks before stripping tags, or code blocks (the init sequence) disappear.
- **Per-milestone requirements:** [`docs/phases/`](docs/phases/). Reference formats are in [`docs/reference/`](docs/reference/).
- **Repo:** `git@github.com:Hayyan-Ace/OBD-Aqua.git`, branch `main`.

## Status (2026-12-09)

| Milestone | State | Notes |
| --- | --- | --- |
| [M0 Scaffold](docs/phases/M0-scaffold.md) | Done | Modules, Hilt, Compose shell, Room schema v1, catalog JSON, JVM tests |
| [M1 Transport and terminal](docs/phases/M1-transport-terminal.md) | Built, **waiting on the car test** | Installed on the phone; no adapter connected yet |
| [M2 ELM session and live data](docs/phases/M2-elm-session-live-data.md) | Built against the demo adapter, **waiting on the car test** | v0.2.0-m2 installed. Tier tuning and the screen boost wait for real throughput numbers |
| [M3 Codes and readiness](docs/phases/M3-codes-readiness.md) | Built against the demo adapter, **waiting on the car test** | v0.3.0-m3 installed. End-of-trip Mode 06 read waits for M5 trips |
| [M4 Toyota data](docs/phases/M4-toyota-data.md) | Planned | |
| [M5 Trips, replay and export](docs/phases/M5-trips-replay-export.md) | Built against the demo adapter and replays, **waiting on car logs** | v0.4.0-m5 installed. Fixtures need car logs; restore not yet tried on the phone |
| [M6 Health engine](docs/phases/M6-health-engine.md) | Planned | |
| [M7 Polish](docs/phases/M7-polish.md) | Planned | |

**Immediate next step:** the developer runs the combined M1 + M2 + M3 car test (Connect, wait for "Live", Debug → Run M1 test, Health at idle, drive ~10 min, Health → Read now, Logs → share; steps in the M1 doc) and sends the zipped session log. It answers the adapter firmware, rejected AT commands, probe results, protocol, socket method, which ECUs answer Mode 01 and the real request rate. It also shows whether `7E8` reports Mode 06 misfire MIDs `A2`–`A5`. Record the answers in `docs/phases/M1-transport-terminal.md` under "Car test results" and tick or adjust the M2/M3 items. Each car log also goes into `obd/src/test/resources/fixtures/` as a regression fixture (see the M5 doc). Until then, work that doesn't depend on the adapter (M6 rule logic and alerts, M7 polish, the M4 discovery tooling) can go ahead against the demo adapter and replays; M4 decodes need car logs for the Toyota offsets.

## How to work on this project

- Build in milestone order. Every milestone must end with something testable on the phone and a short in-car test.
- The developer is a software engineer who installs builds and tests in the car. Work mostly from the session logs they export. Ask for a log rather than guessing adapter behaviour.
- The phone is a **OnePlus 8 (IN2017, T-Mobile variant), Android 13 / API 33**. When it is plugged in over USB, install directly:
  `./gradlew assembleDebug && ~/Android/Sdk/platform-tools/adb install -r app/build/outputs/apk/debug/app-debug.apk`
- Don't swipe up on the phone's home screen through adb: it opens OnePlus "Global Search" with a consent page. Never accept consent screens on the developer's behalf. To look at the app icon, use the App info page:
  `adb shell am start -a android.settings.APPLICATION_DETAILS_SETTINGS -d package:com.example.obd_aqua`
- Push over SSH. HTTPS has no stored credentials on this machine.

## Commands

```bash
./gradlew test                 # JVM unit tests (:transport :elm :obd :health), no device needed
./gradlew assembleDebug        # debug APK -> app/build/outputs/apk/debug/app-debug.apk
./gradlew :obd:test --tests '*SignalCatalogTest*'   # one test class
```

The Gradle daemon runs on JDK 25 (`gradle/gradle-daemon-jvm.properties`). Modules compile to JVM 17.

## Architecture

```
:app  (Android: Compose UI, Hilt, Bluetooth, ConnectionManager, DataStore)
  ├── :data       (Android library: Room DB v3, DAOs, migrations, Hilt DataModule)
  │     └── :health
  └── :health     (pure Kotlin: alert levels, Welford stats, trip boundaries and figures, CSV; rules and baselines later)
        └── :obd        (pure Kotlin: signal catalog JSON, formula language, supported PIDs, PollScheduler, LivePoller, DTC/readiness/freeze frame/Mode 06 in dtc/ and diag/, LogDecoder in replay/)
              └── :elm        (pure Kotlin: ElmLink, ServicePolicy, ObdResponse parser, ElmSession, AdapterProfile, demo adapter in sim/)
                    └── :transport  (pure Kotlin: ObdTransport, raw frame log, session log store, RecordedSession + ReplayTransport in replay/)
```

- Data flows from the car up through each module to the UI. Everything below `:app`/`:data` is plain Kotlin, tested on the JVM.
- `ObdTransport` is the seam: `BluetoothSppTransport` (in `:app`), `SimulatedElm327` (the demo adapter, `:elm/sim`) and `ReplayTransport` (`:transport/replay`) implement it. `LoggingTransport` wraps any transport so every byte is logged first.
- Per connected attempt: transport → `LoggingTransport` → `ElmLink` (one command in flight) → `ElmSession` (init, bus wake, probe, header switching, `7F xx 78` retries, one lock shared with the terminal) → `LivePoller` (bitmaps, `PollScheduler`, decode via `SignalCatalog`, stats).
- `DiagnosticsManager` (`:app`, singleton, created with the app) reads codes, readiness, freeze frame and Mode 06 through the active session once polling starts, then Mode 06 every 45 s and codes every 5 min, and stores them in Room.
- `TripRecorder` (`:app`, singleton, created with the app) turns `ConnectionManager.readings` into trips and samples in Room, tagged with their `TripSource` (CAR, DEMO, REPLAY).
- `ConnectionManager` (`:app`, process singleton) owns the session: one log per Connect press, reconnect backoff, the terminal, and a `Live` state flow that the dashboard and Debug → Live read. `SessionService` (foreground, `connectedDevice`) starts with Connect and stops when the session ends.

Key files:
- `elm/.../ServicePolicy.kt`: the read-only allowlist
- `elm/.../ElmLink.kt`: one command in flight, read to `>`, timeout interrupt
- `elm/.../ObdResponse.kt`: typed ELM errors, header parsing, ISO-TP reassembly
- `elm/.../ElmSession.kt`: init sequence, bus wake, probe → `AdapterProfile`, header switching and filtering
- `elm/.../sim/SimulatedElm327.kt`, `SimulatedCar.kt`: the demo adapter and its pretend car
- `obd/.../poll/PollScheduler.kt`, `LivePoller.kt`; `obd/.../mode01/SupportedPids.kt`
- `obd/.../dtc/DtcDecoder.kt`, `DtcDescriptions.kt` + `obd/src/main/resources/dtc/descriptions.json`; `obd/.../diag/DiagnosticsReader.kt`, `Readiness.kt`, `Mode06.kt`
- `transport/.../log/RawFrameLog.kt`, `SessionLogStore.kt`, `FrameEscaping.kt`: the log format ([reference](docs/reference/raw-log-format.md))
- `transport/.../replay/RecordedSession.kt`, `ReplayTransport.kt`; `obd/.../replay/LogDecoder.kt`; fixtures in `obd/src/test/resources/fixtures/` (`ReplayTest`)
- `health/.../trip/TripTracker.kt`, `TripStats.kt`; `health/.../export/Csv.kt`
- `app/.../trips/TripRecorder.kt`, `TripExport.kt`, `Backup.kt`; `app/.../ui/screens/TripsScreen.kt` (list and trip page), `SettingsScreen.kt`; `app/.../ui/components/TimeChart.kt`
- `obd/src/main/resources/catalog/standard_pids.json`: signal definitions ([reference](docs/reference/signal-catalog.md))
- `obd/.../catalog/Formula.kt`: the formula language
- `app/.../session/ConnectionManager.kt`, `SessionService.kt`, `app/.../bluetooth/BluetoothSppTransport.kt`, `AdapterProfileStore.kt`
- `app/.../ui/screens/DashboardScreen.kt`, `HealthScreen.kt`, `DebugScreen.kt` (Live tab); `app/.../diagnostics/DiagnosticsManager.kt`
- `data/.../db/Migrations.kt`: every schema change needs one
- `data/.../db/Entities.kt`: Room schema (v3); exported JSON in `data/schemas/`

## Rules for the codebase (from the spec, non-negotiable)

1. **Read-only by default.** Only OBD services `01 02 03 06 07 09 0A 21 22` and AT commands may be sent. Service `04` (clear codes) only from an explicit user action with a confirmation dialog (`clearCodesConfirmed = true`). Everything else is rejected in code, including from the debug terminal. All writes go through `ElmLink`, which checks `ServicePolicy` first. Never add a path that writes to the transport without it (the lone-CR timeout interrupt is the only exception).
2. **Signal definitions are data.** Adding a PID means editing catalog JSON, not code.
3. **Log every byte before parsing.** Wrap transports in `LoggingTransport`. Don't parse anything that bypasses it.
4. **Unverified Toyota signals never feed Layer 2 baselines.** Every catalog entry starts `verified: false` until a car log confirms the decode.
5. **Gate engine-derived signals on "engine running" (RPM > 0).** A hybrid stops its engine often, and stopped-engine readings must never enter baselines (`engineRunningOnly` in the catalog).
6. Non-goals: Play Store, iOS, writing to ECUs (coding, resets, actuator tests), other cars.

## Important decisions

| Decision | Why |
| --- | --- |
| `BluetoothSppTransport` lives in `:app`, not `:transport` | The spec puts it in `:transport`, but it needs Android APIs. Keeping `:transport` pure Kotlin keeps its tests on the JVM. |
| Formula mini-language in catalog JSON (`(A*256+B)/4`, `bits()`, `bit()`, `s8()`, `s16()`) | Needed so new PIDs stay JSON-only. Parsed at load time, so a bad formula fails fast. |
| Kotlin pinned to **2.4.21** | Hilt 2.61 can't read Kotlin 2.5 metadata ("maximum supported version is 2.4.0"). Upgrade only when Hilt supports it. |
| Compose BOM pinned to **2026.09.00** | Newer BOMs (Compose UI 1.13) need compileSdk 37.1. Only the `android-37.0` platform is installed and this machine has no `sdkmanager`. Installing 37.1 through Android Studio's SDK Manager would allow upgrading. |
| DataStore **1.2.1** | Chosen conservatively to avoid another compileSdk bump. 1.3.0 is untested here. |
| JUnit **6.1.3** (Jupiter API, same as JUnit 5) in the JVM modules | The current Jupiter release. `:data` and `:app` have no unit tests yet: JUnit 5/6 on Android modules needs the `android-junit5` plugin, which hasn't been checked against AGP 9.5. |
| `ksp.incremental=false` in `gradle.properties` | KSP kept failing with "Number of loaded files in snapshots differs", likely when Android Studio builds at the same time. |
| App ID stays `com.example.obd_aqua` | The developer confirmed the template ID on 2026-12-09. Don't change it: a new ID is a new app, and an uninstall wipes its data. |
| Terminal OBD timeout **10 s** (spec: 1.5 s) | The first OBD request after `ATSP0` runs a protocol search that can take seconds on a clone. `ElmLink` defaults still follow the spec (1.5 s, 5 s for ATZ/ATWS). M2 pins the protocol with `ATSP6`. |
| Timeout recovery sends a lone `\r` (per spec) | Only sent when no `>` arrived, so the adapter should be busy, and a character interrupts it ("STOPPED"). Caveat: on an *idle* ELM327, a lone CR repeats the last command. |
| `ElmLink` drops bytes that arrive between commands | They are already in the raw log. This prevents a late reply from being taken as the answer to the next command. |
| One session log per Connect press | Reconnects stay in the same file (EV lines mark them), so a dropout is visible in one log. |
| Connection state in a process singleton, no foreground service yet | The foreground service is in M2. Until then the session lives only while the process does, so keep the screen on during tests. |
| Room enums stored by name. `sample` PK = `(tripId, signalId, timestampMs)` | Compact long-format table. Caveat: two readings of one signal in the same millisecond would collide. M5 must insert with IGNORE/REPLACE or dedupe. |
| Room schema with real migrations, no destructive fallback | v2 (M3) added `dtc_event.ecu` and `mode06_result`; v3 (M5) added `trip.source`, `sessionId`, `fuelL`, `maxSpeedKmh`. The phone's database migrated in place each time. Copy migration SQL from the exported schema JSON in `data/schemas/` so Room's validation matches. A destructive fallback would wipe learned baselines once M6 exists. |
| `material-icons-extended` 1.7.8 | The library is deprecated and large, but it's the simplest icon source. R8 strips unused icons in release builds. Swap in vector drawables if build time hurts. |
| **Demo adapter** (`SimulatedElm327` + `SimulatedCar`) built into the app | Lets every layer above the transport be built and tested before (and between) car tests. It speaks the real byte protocol, so the whole stack runs unchanged. Its values are invented: logs are tagged `_sim` with SIMULATED in the header, the UI shows a SIMULATED badge, and nothing from it may confirm a decode or set `verified: true`. |
| M2 built before the M1 car log | The developer asked to keep going while the car test was pending. Adapter-specific choices come from the probed `AdapterProfile` (e.g. `ATCRA` only if it worked), so the log should change data, not code. |
| `ElmSession` shares one lock between the poller and the terminal | A terminal sequence runs with the adapter to itself. AT commands that change settings mark the session for re-init, which also re-reads the PID bitmaps. Read-only AT commands (`ATRV`, `ATI`, `AT@1`, `ATDP`, `ATDPN`, …) don't. |
| `7F xx 78` handling: drop the pending frame if the real answer is in the same reply, else ask again (3 tries, 200 ms) | The ELM stops listening at the prompt, so a later answer would be lost. Re-asking a read-only request is harmless. |
| Bus wake (`0100`) waits 10 s | The first request after `ATSP0` runs a protocol search. After 3 failed wakes with a pinned protocol, the session switches to `ATSP0` for the rest of the session. |
| Scheduler: earliest-deadline-first with fixed tier periods (fast 333 ms, medium 1 s, slow 15 s) | Under overload every request slows together and none starves. Prefers the current header until another header's request is 1 s overdue (without the grace, header grouping starved other headers; caught by a test). Engine-only requests drop to 5 s while the engine is stopped. |
| Clear codes has exactly one path: Health dialog → `DiagnosticsManager.clearCodes()` → `ElmSession.clearCodes(userConfirmed = true)` | Spec rule 1. The button shows only while connected and is disabled while the car moves. The terminal still can't send `04` (policy). |
| DTC descriptions as JSON data (145 codes for this engine and hybrid system), not the full SAE list | Same "definitions are data" rule as the catalog. Unknown codes show their SAE J2012 category. Toyota `P3xxx` texts are from Prius-family service info and carry a caution note: confirm with the Aqua manual. |
| `DtcEvent`: one row per code per session (not per read) | Codes are re-read every 5 min; recording each read would fill the table with duplicates. "New" = never seen before in the table. |
| Replay matches commands by time, not position | The scheduler never asks in the recorded order. Each command gets the recorded reply to the same command (same CAN header) nearest the replay clock; nothing within 30 s → `NO DATA`, an unrecorded AT command → `OK`. Every miss is logged once in the replay's own `_replay` log. |
| A replay runs on the recording's clock | `ConnectionManager.now()` is the replay clock during a replay; the poller, readings, trips and dashboard staleness use it, so a 10× replay still gives real durations and distances. |
| Every trip carries a `TripSource` (CAR, DEMO, REPLAY) | Only CAR trips may ever feed baselines (M6). A change of source ends the open trip. Codes and Mode 06 results are written to Room only for CAR; demo rows from before v0.4 are removed at start by time range of the `_sim` logs. |
| Trips under 30 s are dropped | Connect tests and quick checks aren't drives. |
| Fixtures are checked with `LogDecoder`, not a full replay | Decoding each recorded reply is deterministic; a full replay depends on scheduling. `ReplayTest` also replays each fixture to make sure it still runs end to end. |
| Charts: small custom Canvas chart, no library | One dependency fewer, and it does what's needed: min/max thinning, dropout breaks, a shared cursor and engine-off shading. |
| Demo car has a pending `P0303` and cylinder 3 misfires | So Health has something to show. Invented like the rest of the demo. |
| Session lifetime tied to `SessionService`, session object still in `ConnectionManager` | Screens and the terminal reach the session directly; the service only keeps the process foreground and holds a partial wake lock. If the service can't go foreground, the session still runs while the app is open. |
| Adaptive icon only (template bitmaps removed) | minSdk 31 always uses `mipmap-anydpi-v26`. The folder **must keep the `-v26` qualifier**: aapt2 failed to find `mipmap/ic_launcher` when it was renamed to plain `mipmap-anydpi`. |

## Caveats and issues hit so far

- **compileSdk 37.1 requirement:** Compose BOM 2026.12.00 fails with "requires libraries and applications that depend on it to compile against version 37.1". See the BOM decision above.
- **Hilt + Kotlin 2.5:** `hiltJavaCompileDebug` fails on Kotlin 2.5 metadata.
- **KSP snapshot error:** fixed with `ksp.incremental=false`. If it reappears, run `./gradlew :app:clean :data:clean`.
- **`hiltViewModel` moved** to `androidx.hilt.lifecycle.viewmodel.compose` (artifact `hilt-lifecycle-viewmodel-compose`). The old `hilt-navigation-compose` import is deprecated.
- **AGP 9 built-in Kotlin:** Android modules don't apply `org.jetbrains.kotlin.android`. The Compose and serialization plugins are applied by id at the catalog's Kotlin version.
- **Catalog JSON as a Java resource:** it's loaded with `getResourceAsStream` from the `:obd` jar. It's confirmed to be packaged in the APK (`catalog/standard_pids.json`).
- **Reflection socket:** `createRfcommSocket(1)` is a hidden API. It's not yet tested on Android 13 / OxygenOS. The car log will show whether it is reachable.
- **`BLUETOOTH_SCAN`** is requested only to call `cancelDiscovery()` (declared `neverForLocation`). If denied, the cancel is skipped.
- **USB debugging** had to be enabled on the phone (Developer options) before adb could see it.
- **`adb shell pm grant` is blocked** on this OnePlus (needs "Disable permission monitoring" in Developer options). Runtime permission prompts have to be answered on the phone. Notifications were allowed for the app on 2026-12-09 while testing the session notification.
- **The phone already has an "OBDII" device paired** (`01:23:45:67:89:BA`). It is probably the ELM327 clone; the address looks like a clone default.
- **CAN only:** `ObdResponse` assumes CAN with `ATCAF1` (headers 3 or 8 hex digits). A non-CAN protocol with headers on would be mis-parsed. The Aqua is CAN, so this only matters if `ATDPN` says otherwise.
- **Multi-PID Mode 01 requests** (`010C0D05…`) are not used yet. They could multiply throughput, but clones often get them wrong. Try them once real throughput is known.

## Open questions (settle from car logs)

From the spec. Record answers in the relevant phase doc.

1. Adapter firmware string from `ATI` and `AT@1`, and which AT commands it rejects.
2. Protocol reported by `ATDPN` (expected ISO 15765-4 CAN 11-bit 500 kbps, `ATSP6`).
3. Whether `ATCRA` works, or replies must be filtered in software.
4. Real throughput in requests per second (sets the poll tiers).
5. Whether Mode 06 `A2`–`A5` answer through this adapter on this ECU.
6. Whether `7E0` mode 21 exposes per-cylinder misfire counts, and where.
7. Exact byte offsets for `2181 2187 2198 2161 2162` on this car, and the sign of current during regen.
8. Whether `7E3` answers at all.
9. Engine history: was it rebuilt or replaced after the piston failure? Baselines should start from after the repair.
10. Which RFCOMM socket method this adapter accepts.
