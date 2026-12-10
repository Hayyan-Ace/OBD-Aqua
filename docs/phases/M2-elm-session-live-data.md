# M2 — ELM session and live data

**State:** Built and tested against the demo adapter (simulated ELM327). **Waiting on the car test**; the car log decides the open items below.

## Goal

A robust ELM327 session that initialises the clone, learns what it supports, and polls standard Mode 01 data fast enough to drive a dashboard, kept alive with the screen off.

## Inputs from M1

Firmware strings, rejected AT commands, the `ATDPN` protocol, `0100` reply and timing, and the socket method. Read the shared log first and record the answers in the M1 doc.

M2 was built before the M1 car log arrived, against a simulated clone (see "Demo adapter" below). Everything adapter-specific is read from the probed `AdapterProfile` instead of being assumed, so the car log should change data, not code.

## Requirements

### Command queue and framing (extends `ElmLink`)
- [x] One command in flight; write `CMD\r`, read until `>`, strip echoes, `\r`, `\n`, NUL and `SEARCHING...` (`ElmLink`, M1)
- [x] Per-command timeout: 1.5 s for OBD requests, 5 s for `ATZ`. On timeout, send `\r` once, wait for `>`, mark the request failed (`ElmLink`, M1)
- [x] Typed errors, not strings: `NO DATA`, `?`, `CAN ERROR`, `BUFFER FULL`, `STOPPED`, `UNABLE TO CONNECT` (`ElmError`, plus `BUS INIT`, `<RX ERROR`, `<DATA ERROR` tails, `ERRxx`)
- [x] Handle negative response `7F xx 78` (response pending) by waiting for the real answer. `ElmSession` drops the pending frame when the real answer is in the same reply; if only `7F xx 78` came back it asks again (up to 3 times, 200 ms apart), because the ELM stops listening at the prompt
- [x] Parser tolerant of spaces even with `ATS0` (`ObdResponse` strips all whitespace per line)
- [x] With `ATH1`, parse the CAN header on each line so replies are attributed to an ECU (`7E8`, `7EA`, …); a `7DF` broadcast may get several answers. ISO-TP multi-frame reassembly per ECU is done too (pulled forward from M4), as is the headers-off `014` / `0:` format

### Init sequence
```
ATZ          reset, expect the version banner
ATE0         echo off
ATL0         linefeeds off
ATS0         spaces off (keep the parser tolerant of spaces anyway)
ATH1         headers on, so each line says which ECU answered
ATAT1        adaptive timing; ignore "?" and fall back to ATST
ATSP0        auto protocol on first run, then ATDPN; save it and use ATSP6 later
ATCAF1       CAN auto-formatting on
0100         wake the bus and get the first supported-PID bitmap
```
- [x] Save the detected protocol; on later connects pin it (`ATSP6` expected) to skip slow searches. If the pinned protocol fails the bus wake 3 times, the session falls back to `ATSP0` for that session

### Capability probe → `AdapterProfile`
- [x] Run once per adapter (and on "Re-run probe" from Connect): `ATI`, `AT@1`, `ATRV`, `ATDPN`, `ATSH7E2`, `ATCRA7EA`, `ATCRA`, `ATST32`, `ATAT1`, `ATS0`. Runs after the first successful bus wake, so `ATDPN` is meaningful; restores `ATSH7DF` afterwards
- [x] Record OK, `?` or timeout for each; persist the profile (DataStore `adapter_profiles`, JSON per address); write it into the session log (EV `probe …` and `adapter profile: …` lines, and the header of later sessions)
- [x] The session chooses code paths from the profile. Example: if `ATCRA` is rejected, keep headers on and filter replies by header in software. (Replies to physical headers `7E0`–`7E7` are always filtered in software too; `ATCRA` is only sent when the profile says it works. If `ATH1` is refused, replies are parsed without ECU attribution.)

### Supported PIDs and decoding
- [x] Read bitmaps `0100`, `0120`, `0140`, `0160` on every connect; poll only PIDs the car reports (`PidSupport`, per ECU)
- [x] Decode Mode 01 replies through `SignalCatalog` (a request like `0101` can feed several signals)
- [x] Gate engine-derived signals on engine running (RPM > 0): `Reading.engineGated`; the dashboard dims engine-only values while the engine is stopped

### Poll scheduler
- [x] Measure real throughput (requests per second) and fill tiers by priority. First car log: ~12 req/s, falling to ~3 req/s when the clone's adaptive timing got stuck (see M1 "Car test results"). Tiers keep their periods (fast 333 ms, medium 1 s, slow 15 s); four slowly changing signals moved to slow. Under overload the scheduler shares by rate (most overdue relative to its period), so fast signals stay ~3× fresher than medium, and broadcast requests carry a response count when the adapter supports it.
  - Fast (2–4 Hz): RPM, speed, load, HV current
  - Medium (1 Hz): coolant, fuel trims, MAF, timing, SOC, 12 V
  - Slow (every 10–30 s): block voltages, battery temperatures, inverter temperature, Mode 06 counters (later milestones)
  - On demand: codes, readiness, discovery
- [ ] The visible screen may raise priority for its own signals; health-critical signals never drop below their minimum rate. **Partly:** `PollScheduler.setBoost` / `ConnectionManager.setVisibleSignals` exist but no screen calls them yet (the dashboard shows every signal). Engine-only requests drop to every 5 s while the engine is stopped
- [x] Group requests by ECU (header switches cost a round trip): the current header is preferred until a request on another header is 1 s overdue
- [x] Poll-rate stats in Debug: requests per second, timeouts (Debug → Live: per-request Hz, latency, no-data and error counts)

### Dashboard
- [x] Grid of gauges: speed, RPM, coolant, load, fuel trims, 12 V, SOC, HV current and power, engine on/off (HV current and power are placeholders until M4's Toyota data)
- [x] Status strip on top (worst active alert; until M6 shows connection state), with a SIMULATED badge for the demo adapter
- [x] Large numbers, few words, readable in a phone mount

### Foreground service
- [x] Type `connectedDevice`; keeps the session alive with the screen off (verified on the phone with the demo adapter: ~15 req/s through 45 s of screen off). Holds a partial wake lock while the session runs
- [x] Permissions: `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_CONNECTED_DEVICE`, `POST_NOTIFICATIONS` (Android 13 runtime) for its notification. Asked on the first Connect; the session starts whatever the answer
- [x] Reconnect backoff runs while the service runs; the notification offers Disconnect
- [x] Move session ownership from the `ConnectionManager` singleton under the service lifecycle. **As built:** the session still lives in `ConnectionManager` (so screens and the terminal reach it directly), but its lifetime is tied to `SessionService`: Connect starts both, the service stops itself when the session ends, and the session is disconnected if the service is destroyed

### Demo adapter (added, not in the spec)
- [x] `SimulatedElm327` (`:elm/sim`): a pretend ELM327 v2.1 that speaks the real byte protocol (echo, prompt, `SEARCHING...`, headers and spaces on/off, ISO-TP framing, `STOPPED` on interrupt, lone CR repeats the last command)
- [x] `SimulatedCar`: a made-up hybrid on a 4-minute drive loop with two ECUs (`7E8` engine, `7EA` hybrid), cold start, engine stops, SOC drift. **Invented values**; never evidence about the real car
- [x] Scriptable bad-clone behaviour for tests: rejected AT commands, hung requests, dropped frames, `7F xx 78`
- [x] "Demo adapter (simulated)" on the Connect screen; its logs are tagged `_sim` and say SIMULATED in the header; the dashboard shows a SIMULATED badge

### Terminal and polling together
- [x] A terminal command or sequence takes the adapter to itself (`ElmSession.exclusive`); polling waits
- [x] After an AT command that changes settings (anything but `ATRV ATI AT@1 ATDP ATDPN …`), the session re-initialises and re-reads the bitmaps before polling again
- [x] Debug → Live → Pause polling, for quiet terminal work

## Car test

Combined with the M1 test (see [M1](M1-transport-terminal.md#car-test-developer)): Connect, run the M1 test from Debug, then drive about 10 minutes with the dashboard open. Check values against the car's own gauges (speed, coolant indicator, SOC display). Send back the log.

What to look for in the log:
- `EV probe …` lines and `EV adapter profile: …`: the clone's real capabilities
- `EV supported PIDs: …`: which ECUs answer and what they report (does `7EA` answer Mode 01? is `015B` there?)
- requests per second and timeouts (Debug → Live shows them; the log has every TX/RX with timestamps)
- whether the dashboard values track the car's gauges, especially speed and SOC

## Tests

- [x] Typed error parsing, `7F xx 78` handling, header-attributed multi-ECU replies (`ObdResponseTest`, `ElmSessionTest`)
- [x] Init and probe against a scripted bad clone (rejects listed AT commands, drops a frame, random timeouts, prints `SEARCHING...`) (`ElmSessionTest`, `LivePollerTest`)
- [x] Scheduler fairness and tier minimums (`PollSchedulerTest`; the overload test caught a starvation bug in header grouping, fixed with the 1 s grace)
- [x] Replay of the real car log as a regression fixture (`car_20261209_221603`)

## Open questions this answers

Protocol, `ATCRA` support, real throughput (→ tier rates).
