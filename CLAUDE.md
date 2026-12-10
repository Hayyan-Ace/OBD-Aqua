# OBD-Aqua

A personal, sideloaded Android app that reads live data from a **2013 Toyota Aqua (NHP10, 1NZ-FXE hybrid)** through a cheap **ELM327 v2.1 Bluetooth Classic clone**. It learns what normal looks like for this car and alerts on abnormal behaviour. It is not for the Play Store.

- **Full spec:** Claude Doc "Aqua OBD — Android App Spec": https://claude.ai/artifact/Fcqcm8Y6Vvgea3SNxN9KHj. Read it with the Claude Docs tools, not a web fetch. When reading the raw XML, extract `<![CDATA[...]]>` blocks before stripping tags, or code blocks (the init sequence) disappear.
- **Per-milestone requirements:** [`docs/phases/`](docs/phases/). Reference formats are in [`docs/reference/`](docs/reference/).
- **Repo:** `git@github.com:Hayyan-Ace/OBD-Aqua.git`, branch `main`.

## Status (2026-12-11)

| Milestone | State | Notes |
| --- | --- | --- |
| [M0 Scaffold](docs/phases/M0-scaffold.md) | Done | Modules, Hilt, Compose shell, Room schema v1, catalog JSON, JVM tests |
| [M1 Transport and terminal](docs/phases/M1-transport-terminal.md) | Done: first car test 2026-12-09 | Results in the M1 doc ("Car test results") |
| [M2 ELM session and live data](docs/phases/M2-elm-session-live-data.md) | Done: works on the car | v0.5.0 fixes from the car log (probe by effect, response count, slow-reply watchdog, rate-share scheduler). The screen boost still has no caller |
| [M3 Codes and readiness](docs/phases/M3-codes-readiness.md) | Done: codes, freeze frame and readiness confirmed on the car (`P0443`) | Mode 06 bitmap is empty on this ECU; v0.5 asks `A2`–`A5` directly. Clear codes not tried on the car |
| [M4 Toyota data](docs/phases/M4-toyota-data.md) | Hybrid data works (v0.7.0-m4): blocks, pack, current, MG1/MG2 verified on a drive | The clone reaches the hybrid ECU by broadcast service 21. Open: byte-grid discovery view, engine misfire counters (mode 21), temperatures unverified |
| [M5 Trips, replay and export](docs/phases/M5-trips-replay-export.md) | Built; first car fixture added | Restore not yet tried on the phone |
| [M6 Health engine](docs/phases/M6-health-engine.md) | Built (v0.6.0-m6), **waiting on a week of car driving** | Layers 1, 2 and 4, alerts and notifications, "This is normal", thresholds in Settings. Layer 3 and the HV rules wait for M4 signals |
| [M7 Polish](docs/phases/M7-polish.md) | Planned | |

**Immediate next step:** keep driving normally with v0.7.0-m4 so M6 learns baselines (10 car drives or 5 engine hours), then review alerts and baselines together. Before that, set Settings → Alerts and baselines → Restart learning if the engine repair date matters (open question 9). M4 leftovers: the byte-grid discovery view and the engine ECU's misfire counters (sweep `7E0` mode 21 with the engine running). M7 polish can go ahead against replays.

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
  └── :health     (pure Kotlin: HealthEngine with Layer 1 rules, learned baselines, anomaly detector, trends; reference values JSON; trip boundaries and figures, CSV)
        └── :obd        (pure Kotlin: signal catalog JSON, formula language, supported PIDs, PollScheduler, LivePoller, DTC/readiness/freeze frame/Mode 06 in dtc/ and diag/, LogDecoder in replay/)
              └── :elm        (pure Kotlin: ElmLink, ServicePolicy, ObdResponse parser, ElmSession, AdapterProfile, demo adapter in sim/)
                    └── :transport  (pure Kotlin: ObdTransport, raw frame log, session log store, RecordedSession + ReplayTransport in replay/)
```

- Data flows from the car up through each module to the UI. Everything below `:app`/`:data` is plain Kotlin, tested on the JVM.
- `ObdTransport` is the seam: `BluetoothSppTransport` (in `:app`), `SimulatedElm327` (the demo adapter, `:elm/sim`) and `ReplayTransport` (`:transport/replay`) implement it. `LoggingTransport` wraps any transport so every byte is logged first.
- Per connected attempt: transport → `LoggingTransport` → `ElmLink` (one command in flight) → `ElmSession` (init, bus wake, probe, header switching, `7F xx 78` retries, one lock shared with the terminal) → `LivePoller` (bitmaps, `PollScheduler`, decode via `SignalCatalog`, stats).
- `DiagnosticsManager` (`:app`, singleton, created with the app) reads codes, readiness, freeze frame and Mode 06 through the active session once polling starts, then Mode 06 every 45 s and codes every 5 min, and stores them in Room.
- `HealthMonitor` (`:app`, singleton, created with the app) runs `HealthEngine` on the readings, new codes and Mode 06 reads: alerts go to Room and notifications (`AlertNotifier`), learned bins are saved every 10 s, and a finished car trip is checked against its own history.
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
- `obd/src/main/resources/catalog/standard_pids.json`, `toyota_hybrid.json` (header `7E2`, service 21): signal definitions ([reference](docs/reference/signal-catalog.md))
- `obd/.../catalog/Formula.kt`: the formula language
- `app/.../session/ConnectionManager.kt`, `SessionService.kt`, `app/.../bluetooth/BluetoothSppTransport.kt`, `AdapterProfileStore.kt`
- `app/.../ui/screens/DashboardScreen.kt`, `HealthScreen.kt`, `DebugScreen.kt` (Live tab); `app/.../diagnostics/DiagnosticsManager.kt`
- `data/.../db/Migrations.kt`: every schema change needs one
- `data/.../db/Entities.kt`: Room schema (v5); exported JSON in `data/schemas/`
- `health/.../HealthEngine.kt`, `rules/HardRules.kt`, `baseline/` (`OperatingBin`, `BaselineSignals`, `BaselineModel`, `AnomalyDetector`), `trend/Trends.kt`, `hv/BlockResistance.kt` + `hv/BlockTrend.kt` (per-block resistance per trip, rising-block alert), `HealthSettings.kt`; `health/src/main/resources/health/reference.json` (Toyota and owner-reported reference values with sources)
- `app/.../health/HealthMonitor.kt`, `AlertNotifier.kt`, `HealthPrefs.kt`; `app/.../ui/screens/HealthInsights.kt` (Alerts, Baselines, Trends, Reference cards and the alert page), `HealthSettingsUi.kt`
- `app/.../ui/screens/XrayScreen.kt`: 3D x-ray view (SceneView); `obd/.../xray/XrayMap.kt`: code → ranked parts; assets in `app/src/main/assets/models/` are generated by `design/3d/scripts/` (see `design/3d/README.md`)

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
| Room schema with real migrations, no destructive fallback | v2 (M3) added `dtc_event.ecu` and `mode06_result`; v3 (M5) added `trip.source`, `sessionId`, `fuelL`, `maxSpeedKmh`; v4 (M6) added `baseline_bin.toleranceScale`; v5 (M4) added `hv_block_trip`. The phone's database migrated in place each time. Copy migration SQL from the exported schema JSON in `data/schemas/` so Room's validation matches. A destructive fallback would wipe learned baselines once M6 exists. |
| `material-icons-extended` 1.7.8 | The library is deprecated and large, but it's the simplest icon source. R8 strips unused icons in release builds. Swap in vector drawables if build time hurts. |
| **Demo adapter** (`SimulatedElm327` + `SimulatedCar`) built into the app | Lets every layer above the transport be built and tested before (and between) car tests. It speaks the real byte protocol, so the whole stack runs unchanged. Its values are invented: logs are tagged `_sim` with SIMULATED in the header, the UI shows a SIMULATED badge, and nothing from it may confirm a decode or set `verified: true`. |
| M2 built before the M1 car log | The developer asked to keep going while the car test was pending. Adapter-specific choices come from the probed `AdapterProfile` (e.g. `ATCRA` only if it worked), so the log should change data, not code. |
| `ElmSession` shares one lock between the poller and the terminal | A terminal sequence runs with the adapter to itself. AT commands that change settings mark the session for re-init, which also re-reads the PID bitmaps. Read-only AT commands (`ATRV`, `ATI`, `AT@1`, `ATDP`, `ATDPN`, …) don't. |
| `7F xx 78` handling: drop the pending frame if the real answer is in the same reply, else ask again (3 tries, 200 ms) | The ELM stops listening at the prompt, so a later answer would be lost. Re-asking a read-only request is harmless. |
| Bus wake (`0100`) waits 10 s | The first request after `ATSP0` runs a protocol search. After 3 failed wakes with a pinned protocol, the session switches to `ATSP0` for the rest of the session. |
| Scheduler: fixed tier periods (fast 333 ms, medium 1 s, slow 15 s); the next request is the one most overdue relative to its period | Under overload each request keeps a share proportional to its rate and none starves. (Earliest-deadline-first, before v0.5, became a round robin on the car at 3 req/s: speed every 4 s.) Prefers the current header until another header's request is 1 s overdue (without the grace, header grouping starved other headers; caught by a test). Engine-only requests drop to 5 s while the engine is stopped. |
| Clear codes has exactly one path: Health dialog → `DiagnosticsManager.clearCodes()` → `ElmSession.clearCodes(userConfirmed = true)` | Spec rule 1. The button shows only while connected and is disabled while the car moves. The terminal still can't send `04` (policy). |
| DTC descriptions as JSON data (145 codes for this engine and hybrid system), not the full SAE list | Same "definitions are data" rule as the catalog. Unknown codes show their SAE J2012 category. Toyota `P3xxx` texts are from Prius-family service info and carry a caution note: confirm with the Aqua manual. |
| `DtcEvent`: one row per code per session (not per read) | Codes are re-read every 5 min; recording each read would fill the table with duplicates. "New" = never seen before in the table. |
| Replay matches commands by time, not position | The scheduler never asks in the recorded order. Each command gets the recorded reply to the same command (same CAN header) nearest the replay clock; nothing within 30 s → `NO DATA`, an unrecorded AT command → `OK`. Every miss is logged once in the replay's own `_replay` log. |
| A replay runs on the recording's clock | `ConnectionManager.now()` is the replay clock during a replay; the poller, readings, trips and dashboard staleness use it, so a 10× replay still gives real durations and distances. |
| Every trip carries a `TripSource` (CAR, DEMO, REPLAY) | Only CAR trips may ever feed baselines (M6). A change of source ends the open trip. Codes and Mode 06 results are written to Room only for CAR; demo rows from before v0.4 are removed at start by time range of the `_sim` logs. |
| Health engine in `:health`, run by `HealthMonitor` | Pure Kotlin so every rule is a JVM test, including the car fixture through the whole engine (`CarFixtureHealthTest`). |
| Only CAR data teaches baselines; replays are scored, the demo never is | Spec rule 4 and the `TripSource` decision. The demo's invented values against the car's baselines would be noise. |
| Layer 2 learns only verified signals (and values derived from them), only with the engine running | Spec rules 4 and 5. `HealthEngine.trusted` checks `verified`; `maf_per_rev` is trusted when MAF and RPM are. |
| Learned bins skip samples beyond 3 σ, and use a per-signal minimum σ | A developing fault must not become "normal"; a very steady bin (LTFT moves in 0.78 % steps) must not alert on one step. |
| Reference values are data with a source and confidence | The developer asked for official values. Only some are Toyota-published; the file says which. They set some rule defaults and are shown beside the baselines, never as the baseline. |
| Slow-reply watchdog: timing re-sent, then one re-init, then it gives up for the session | A replay of the car log showed it re-initialising every minute when slowness persists. |
| Hybrid data by broadcast service 21 | The clone ignores `ATSH`, but the hybrid ECU answers broadcast `21xx` as `7EA`; `filterByEcu` keeps it. `LogDecoder` matches a broadcast-logged request to any catalog entry with that request, filtered by that entry's reply id. |
| Hybrid signals verified by physics, not plausibility | Blocks must add up to the pack; MG1/MG2/engine must fit the planetary gear (78/30) and the P410 motor reduction (2.636); current must be negative under regen. |
| HV block health = resistance against the pack, per trip, and only a sustained rise alerts | The resting voltage shows charge imbalance, not ageing; a block's offset from the pack average fitted against current shows its internal resistance. Block 3 already sits ~+5 mΩ: that is its normal until it rises over 3 trips. |
| Trips under 30 s are dropped | Connect tests and quick checks aren't drives. |
| Fixtures are checked with `LogDecoder`, not a full replay | Decoding each recorded reply is deterministic; a full replay depends on scheduling. `ReplayTest` also replays each fixture to make sure it still runs end to end. |
| Charts: small custom Canvas chart, no library | One dependency fewer, and it does what's needed: min/max thinning, dropout breaks, a shared cursor and engine-off shading. |
| Demo car has a pending `P0303` and cylinder 3 misfires | So Health has something to show. Invented like the rest of the demo. |
| Session lifetime tied to `SessionService`, session object still in `ConnectionManager` | Screens and the terminal reach the session directly; the service only keeps the process foreground and holds a partial wake lock. If the service can't go foreground, the session still runs while the app is open. |
| 3D x-ray view on **SceneView 4.79.0** (Filament 1.77.3) | Built against exactly our Kotlin 2.4.21 and Compose BOM 2026.09.00. Its INTERNET and VIBRATE permissions are removed in the manifest (`tools:node="remove"`): the model is a local asset. `autoCenterContent = false` so the model keeps the parts list's coordinates. Highlights are set on each part's own Filament material instance (base colour, depth test off, priority 7) |
| X-ray data is generated, not hand-edited | `parts_manifest.json` and the GLB come from `design/3d/scripts/export.py` (in Blender), `dtc_map.json` from `dtc_map.py`. `XrayMapTest` (in `:obd`) reads the shipped asset files and fails if a described code has no entry |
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
- **The adapter** is the paired "OBDII" (`01:23:45:67:89:BA`): an **ELM327 v1.5 clone** (sold as v2.1). It says `OK` to `ATSH` and `ATCRA` and ignores both, so every request is broadcast and replies are filtered by ECU in software (`AdapterProfile.headerSwitchWorks`). `ATRV` reads ~2.7 V high; use PID `0142`. `ATZ` is not a real reset and once didn't answer from the terminal. After a stray frame its adaptive timing got stuck at ~335 ms per reply (see the M1 doc).
- **CAN only:** `ObdResponse` assumes CAN with `ATCAF1` (headers 3 or 8 hex digits). A non-CAN protocol with headers on would be mis-parsed. The Aqua is CAN, so this only matters if `ATDPN` says otherwise.
- **Multi-PID Mode 01 requests** (`010C0D05…`) are not used yet. They could multiply throughput, but clones often get them wrong. Try them after the response count has been tried on the car.
- **Response count** (`01042`): sent only when the probe saw `01001` stop after one ECU. `ServicePolicy` allows a trailing count digit (1–F) on read services only; replay and `LogDecoder` strip it (`RecordedSession.requestOf`).

- **kotlin-math inline operators** (`Float3 + Float3`, `* Float`, from SceneView) are compiled for JVM 21 and fail to inline into the app's JVM 17 code (`INLINE_FROM_HIGHER_PLATFORM`). Write the vector maths out by hand, or raise the app's JVM target.
- **The headless emulator** (`Medium_Phone_API_37.0`) shows as `unauthorized` to adb: the USB-debugging prompt needs its window. Start it with a window once and allow it.

## Open questions (settle from car logs)

From the spec. Record answers in the relevant phase doc.

1. Adapter firmware string from `ATI` and `AT@1`, and which AT commands it rejects. **Answered:** `ELM327 v1.5` / `OBDII to RS232 Interpreter`; rejects nothing, but ignores `ATSH` and `ATCRA`.
2. Protocol reported by `ATDPN` (expected ISO 15765-4 CAN 11-bit 500 kbps, `ATSP6`). **Answered:** `A6`.
3. Whether `ATCRA` works, or replies must be filtered in software. **Answered:** software filter; `ATCRA` is ignored. `ATCF7E8`/`ATCM7FF` are ignored too (addressing test, 2026-12-10).
4. Real throughput in requests per second (sets the poll tiers). **Answered:** ~12/s, ~3/s after the clone's timing got stuck.
5. Whether Mode 06 `A2`–`A5` answer through this adapter on this ECU. **Answered: no.** The `0600` bitmap is empty and direct `06A2`–`06A5` get `NO DATA` (2026-12-10/11). Misfire counts have to come from mode 21 (question 6).
6. Whether `7E0` mode 21 exposes per-cylinder misfire counts, and where. **Open:** `7E8` answers ~45 mode 21 identifiers; none identified yet.
7. Exact byte offsets for `2181 2187 2198 2161 2162` on this car, and the sign of current during regen. **Answered** (M4 doc): offsets after `61 xx`; positive = discharge, negative under regen. `2187` temperatures not yet verified.
8. Whether `7E3` answers at all. **Answered for this clone:** no `7EB` reply to any broadcast; the hybrid ECU (`7EA`) carries the battery data.
9. Engine history: was it rebuilt or replaced after the piston failure? Baselines should start from after the repair.
10. Which RFCOMM socket method this adapter accepts. **Answered:** SECURE.
