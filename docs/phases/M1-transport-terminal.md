# M1 — Transport and terminal

**State:** Built and installed on the phone (commit `4e9944e`, icon `28c896f`). **Waiting on the car test.**

## Goal

Connect to the ELM327 clone over Bluetooth Classic, log every byte, and give the developer a terminal to talk to it, so the first car log answers the basic adapter questions.

## Requirements

### Connecting
- [x] List bonded devices (needs the `BLUETOOTH_CONNECT` runtime permission); user picks one; MAC address remembered (DataStore)
- [x] No scanning: the adapter is already paired
- [x] Cancel discovery, then `createRfcommSocketToServiceRecord` with SPP UUID `00001101-0000-1000-8000-00805F9B34FB`
- [x] Fallbacks: `createInsecureRfcommSocketToServiceRecord`, then reflection `createRfcommSocket(1)`
- [x] Log which method worked and try it first next time
- [x] On disconnect, retry with backoff 1, 2, 5, 10 s (until the user taps Disconnect; the foreground service arrives in M2)

### Raw frame log
- [x] One file per session `session_<yyyyMMdd_HHmmss>.log` in app-private storage (`filesDir/logs`)
- [x] Rotated at 20 MB; last 50 sessions kept
- [x] One line per event: `<epoch_ms> <TX|RX|EV> <payload>`; EV lines for connects, errors, socket attempts
- [x] Header block: app version, phone model, Android version, adapter, protocol (adapter profile placeholder until M2)
- [x] Every byte logged before any parsing (`LoggingTransport`)

### Terminal and policy
- [x] Debug terminal: type a command, see the reply (echo, NUL and `SEARCHING...` stripped), timing and outcome
- [x] Service allowlist enforced for terminal commands (`ElmLink` checks `ServicePolicy` before writing)
- [x] One-tap "Run M1 test" sequence
- [x] Live frame log view

### Sharing
- [x] Share any session as a zip through the Android share sheet (FileProvider, `cache/share/`)

## What was built

| Piece | Where |
| --- | --- |
| `FrameEscaping`, `RawFrameLog`, `SessionLogStore`, `LoggingTransport` | `:transport` `log/` |
| `FakeTransport` test fixture | `transport/src/testFixtures` |
| `ElmLink`, `ElmReply` | `:elm` |
| `SocketMethod`, `BluetoothSppTransport`, `AdapterPrefs` | `:app` `bluetooth/` |
| `ConnectionManager`, `LogSharing` | `:app` `session/` |
| Connect screen; Debug screen (Terminal, Frames, Logs, Catalog tabs) | `:app` `ui/screens/` |
| Adaptive app icon (drop + pulse) | `app/src/main/res/drawable`, `mipmap-anydpi-v26` |

Tests: 99 JVM tests (escaping round trip for all 256 bytes, rotation, pruning, zip, TX-before-write ordering, prompt framing across chunks, timeout interrupt, policy rejection, stale-byte drop, serialised sends).

## Car test (developer)

M2 and M3 are built too, so one session in the car covers all three milestones.

1. Plug the adapter in; ignition on or READY.
2. App → Bluetooth icon → grant permission → pick the adapter (the phone already has one paired as "OBDII", `01:23:45:67:89:BA`) → **Connect**. Allow notifications if asked (the session notification).
3. Wait for the dashboard strip to say **Live**. On the first connect the app initialises the adapter, wakes the bus, probes the adapter and reads the supported PIDs, all logged.
4. Debug → Terminal → **Run M1 test**: `ATZ ATI AT@1 ATRV ATSP0 0100 ATDPN`. Polling pauses while it runs, then the session re-initialises.
5. Open **Health** at idle (M3): codes, readiness and Mode 06 read by themselves; tap **Read now** if they haven't. Don't clear codes.
6. Drive about 10 minutes with the dashboard open (M2 car test). The screen can go off.
7. After the drive, Health → **Read now** once more (M3).
8. Debug → Logs → share the newest session zip and send it back.
9. If it won't connect, share the log anyway: it records each socket method tried and why it failed.

## Car test results

First car log: `session_20261209_221603` (2026-12-09, v0.4.0-m5, about 7 minutes of driving, 2470 requests). Kept as the regression fixture `obd/src/test/resources/fixtures/car_20261209_221603.log`.

| Question | Answer | Log |
| --- | --- | --- |
| Socket method that worked | `SECURE` (`createRfcommSocketToServiceRecord`), first try, connected in 1.9 s | `EV socket SECURE: connected` |
| `ATI` / `AT@1` firmware strings | `ELM327 v1.5` / `OBDII to RS232 Interpreter`: a v1.5 clone, not v2.1 as sold. `ATZ` answers `OKELM327 v1.5` in ~90 ms, so it isn't a real reset | probe lines |
| `ATRV` voltage (ignition on / READY) | 16.9–17.0 V while PID `0142` says 14.1–14.3 V: the clone's ATRV reads ~2.7 V high. Use `0142` | `ATRV` replies |
| `0100` reply and timing | `7E8 41 00 BE 3F A8 13`, `7EA 41 00 98 3A 80 13`; ~140 ms | |
| `ATDPN` protocol | `A6` (auto, found ISO 15765-4 CAN 11-bit 500 kbps), pinned with `ATSP6` after that | |
| Anything rejected with `?` | Nothing. **But `ATSH` and `ATCRA` say `OK` and do nothing**: after `ATSH7E0` + `ATCRA7E8`, `020000` was answered by both `7E8` and `7EA`. Every request goes out broadcast; only the software filter kept values right | `020000` replies after `ATSH7E0` |
| Drops or reconnects | None | |
| Probe results, `ATCRA` support | v0.4 recorded "ATCRA works" from the `OK`; wrong (above). v0.5 probes by effect (`ATSH7E0 then 0100`, `ATCRA7E8 then 0100`, `01001`) | `EV probe` |
| ECUs answering `0100` and their PIDs | `7E8` engine: 01 03 04 05 06 07 0B 0C 0D 0E 0F 10 11 13 15 1C 1F 20 21 24 2C 2E 30 31 33 34 3C 3E 40 42 43 44 45 47 4C 4D 4E. `7EA` hybrid: 01 04 05 0B 0C 0D 0F 11 1C 1F 20 21 30 31 33 40 42 46 49 4A 4D 4E 5B 60 65. `7E9` sent one stray frame | `EV supported PIDs` |
| Requests per second while polling | ~12/s (median 75 ms) for the first 160 s. Then, right after a duplicated frame and a stray `7E9` frame, **every request took ~335 ms (~3/s) until the end**: the clone's adaptive timing stuck on a long wait | latency per 20 s window |
| Codes and readiness | Stored and pending `P0443` (EVAP purge VSV circuit) from `7E8`, MIL on; freeze frame read (load 85 %, 1407 rpm, 45 km/h, coolant 72 °C). Permanent codes (`0A`): no ECU answers, so not supported. Readiness: all supported monitors complete | `EV diagnostics` |
| Mode 06 MIDs from `7E8`; do `A2`–`A5` answer? | `0600` answered `46 00 00 00 00 00`: no MIDs announced. `A2`–`A5` not tried directly; v0.5 asks them once when the bitmap is empty | `0600` reply |

### What changed because of it (v0.5.0)

- **Probe by effect.** `ATSH` and `ATCRA` are tested by sending `0100` and checking who answers. Profile version 2; old profiles are probed again. When `ATSH` is ignored, the session stops sending it (no wasted round trip) and filters replies in software.
- **Response count.** If the adapter honours `01001`, broadcast Mode 01 requests carry the number of ECUs that support the PID (`01042`), so the adapter returns as soon as they answered instead of waiting out its timer. This avoids the ~335 ms wait.
- **Slow-reply watchdog.** If the median reply time over 21 requests stays above 250 ms, the session re-sends `ATST32`/`ATAT1`, and if still slow a minute later, re-initialises. Both steps are logged.
- **Scheduler.** It picks the request most overdue relative to its period, so under overload fast signals stay ~3× fresher than medium ones (before: a round robin, speed every ~4 s at 3 req/s).
- **Catalog.** The 15 standard signals are `verified: true`, each noting the log values that confirmed it. Intake air, catalyst, module voltage and long-term fuel trim moved to the slow tier (15 s).
- **Codes.** `P0443` and the other EVAP codes are in the description table. Permanent codes show "not supported" instead of "None".
- **Terminal.** The M1 test no longer sends `ATZ` (no answer from the terminal; the lone CR then repeated `0105`). New **Addressing test** button for M4 (below).

### Next car test

1. Connect and drive as before; check that `EV adapter profile` now says `ATSH ignored` (or not) and whether `response count works`.
2. Debug → **Addressing test**, with the car READY. It tries `ATSH` with spaces, the CAN filter and mask (`ATCF`/`ATCM`) in place of `ATCRA`, and the Toyota service 21 blocks addressed and broadcast. It tells whether M4 can reach the hybrid ECU with this adapter at all.
3. Logs → share.

## Deviations from the spec

- `BluetoothSppTransport` is in `:app` (needs Android); `:transport` stays pure Kotlin.
- Terminal OBD requests wait up to 10 s, not 1.5 s, for the protocol search after `ATSP0`. AT commands use the spec timeouts.
