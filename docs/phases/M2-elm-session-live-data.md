# M2 — ELM session and live data

**State:** Next. Start from the M1 car log.

## Goal

A robust ELM327 session that initialises the clone, learns what it supports, and polls standard Mode 01 data fast enough to drive a dashboard, kept alive with the screen off.

## Inputs from M1

Firmware strings, rejected AT commands, the `ATDPN` protocol, `0100` reply and timing, and the socket method. Read the shared log first and record the answers in the M1 doc.

## Requirements

### Command queue and framing (extends `ElmLink`)
- [ ] One command in flight; write `CMD\r`, read until `>`, strip echoes, `\r`, `\n`, NUL and `SEARCHING...` (partly done in M1)
- [ ] Per-command timeout: 1.5 s for OBD requests, 5 s for `ATZ`. On timeout, send `\r` once, wait for `>`, mark the request failed (done in M1)
- [ ] Typed errors, not strings: `NO DATA`, `?`, `CAN ERROR`, `BUFFER FULL`, `STOPPED`, `UNABLE TO CONNECT`
- [ ] Handle negative response `7F xx 78` (response pending) by waiting for the real answer
- [ ] Parser tolerant of spaces even with `ATS0`
- [ ] With `ATH1`, parse the CAN header on each line so replies are attributed to an ECU (`7E8`, `7EA`, …); a `7DF` broadcast may get several answers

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
- [ ] Save the detected protocol; on later connects pin it (`ATSP6` expected) to skip slow searches

### Capability probe → `AdapterProfile`
- [ ] Run once per adapter (and on "Re-run probe" from Connect): `ATI`, `AT@1`, `ATRV`, `ATDPN`, `ATSH7E2`, `ATCRA7EA`, `ATCRA`, `ATST32`, `ATAT1`, `ATS0`
- [ ] Record OK, `?` or timeout for each; persist the profile; write it into the session log header
- [ ] The session chooses code paths from the profile. Example: if `ATCRA` is rejected, keep headers on and filter replies by header in software

### Supported PIDs and decoding
- [ ] Read bitmaps `0100`, `0120`, `0140`, `0160` on every connect; poll only PIDs the car reports
- [ ] Decode Mode 01 replies through `SignalCatalog` (a request like `0101` can feed several signals)
- [ ] Gate engine-derived signals on engine running (RPM > 0)

### Poll scheduler
- [ ] Measure real throughput (requests per second) and fill tiers by priority:
  - Fast (2–4 Hz): RPM, speed, load, HV current
  - Medium (1 Hz): coolant, fuel trims, MAF, timing, SOC, 12 V
  - Slow (every 10–30 s): block voltages, battery temperatures, inverter temperature, Mode 06 counters (later milestones)
  - On demand: codes, readiness, discovery
- [ ] The visible screen may raise priority for its own signals; health-critical signals never drop below their minimum rate
- [ ] Group requests by ECU (header switches cost a round trip)
- [ ] Poll-rate stats in Debug: requests per second, timeouts

### Dashboard
- [ ] Grid of gauges: speed, RPM, coolant, load, fuel trims, 12 V, SOC, HV current and power, engine on/off
- [ ] Status strip on top (worst active alert; until M6 shows connection state)
- [ ] Large numbers, few words, readable in a phone mount

### Foreground service
- [ ] Type `connectedDevice`; keeps the session alive with the screen off
- [ ] Permissions: `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_CONNECTED_DEVICE`, `POST_NOTIFICATIONS` (Android 13 runtime) for its notification
- [ ] Reconnect backoff runs while the service runs; the notification offers Disconnect
- [ ] Move session ownership from the `ConnectionManager` singleton under the service lifecycle

## Car test

10 minutes of driving. Check values against the car's own gauges (speed, coolant indicator, SOC display). Send back the log.

## Tests to add

- Typed error parsing, `7F xx 78` handling, header-attributed multi-ECU replies
- Init and probe against a scripted bad clone (rejects listed AT commands, drops a frame, random timeouts, prints `SEARCHING...`)
- Scheduler fairness and tier minimums

## Open questions this answers

Protocol, `ATCRA` support, real throughput (→ tier rates).
