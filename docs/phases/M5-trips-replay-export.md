# M5 — Trips, replay and export

**State:** Built and tested against the demo adapter and replays (v0.4.0-m5). **Waiting on car logs** for the fixtures and the two-trip car test.

## Goal

Record trips into Room, replay any session log through the whole app (on the phone and in tests), and export data.

## Requirements

### Trips
- [x] Trip starts with the first data; ends after 2 minutes without data (`TripTracker`, on the session clock). A replay's trip ends with the replay; a change of data source (car, demo, replay) ends the open trip; trips under 30 s are dropped; a trip left open by a killed process is closed from its samples at the next start
- [x] `Trip` row: start, end, distance, duration, summary statistics (EV share, average consumption estimate, alert count). Plus `source`, `sessionId`, fuel estimate and top speed (schema v3). `TripSummary` gets warm LTFT, idle RPM spread and the last Mode 06 misfire EWMAs. Alert count stays 0 until M6. See `TripStats` for the maths: speed integrated with dropouts over 5 s skipped, EV share by distance, fuel from MAF at 14.7:1 and 745 g/L
- [x] Trips screen: list with distance, duration, EV share, average consumption estimate, alert count; open a trip for charts; export CSV. Trips show DEMO/REPLAY badges; a trip page has its figures, a chart per signal with a shared cursor and engine-off shading, Export CSV and Delete; the list can delete all finished demo and replay trips

### Samples in Room
- [x] `Sample (tripId, timestamp, signalId, value)` in long format, inserted in batches every 1.5 s (from `LivePoller.fresh`, which is never conflated)
- [x] Handle the composite primary key `(tripId, signalId, timestampMs)`: `SampleDao.insertAll` uses IGNORE

### Replay
- [x] `ReplayTransport` (pure Kotlin, `:transport`): reads a session log and answers each TX with the recorded RX, at recorded or accelerated timing. **Matched by time, not position:** the app's scheduler never asks in the recorded order, so each command gets the recorded reply to the same command under the same CAN header nearest the replay clock. No recorded answer within 30 s → `NO DATA`; an AT command never recorded → `OK`; lone CR → `STOPPED`. Each miss is logged once
- [x] Parse the log with `FrameEscaping.unescape` (exact byte round trip) and handle `_partN` files (`RecordedSession`, which also tracks `ATSH` and `ATH0/1` per exchange)
- [x] The whole app (dashboard, health engine, trips) runs against a replayed log, on the phone and in unit tests. Phone: Connect → "Replay a recorded session" (1×/4×/10×/30×). The session uses the recording's clock, so trips and charts keep the real timing at any speed. A replay writes its own `_replay` session log. Tests: `ReplayTest` runs the stack below the UI
- [x] Recorded logs from M1–M4 go into `src/test/resources/fixtures/` as regression tests: each must decode to the same values after every change. **Harness built** (`obd/src/test/resources/fixtures/`, `LogDecoder`, `<name>.expected.tsv`); the demo fixture plus the first car log `car_20261209_221603` (2026-12-09). Add each car log as it arrives, regenerate with `REGEN_FIXTURES=1`, review the TSV by hand

### Charts
- [x] Pick one: Vico or a small custom Canvas chart, and keep it. **Custom Canvas** (`ui/components/TimeChart.kt`): no dependency, min/max thinning to ~500 buckets, breaks at dropouts

### Export
- [x] Per trip, wide CSV: one row per second, one column per signal, units in the header (`Csv.wide`: a row per second that has data, the last value of each signal in that second; UTF-8 with BOM for Excel)
- [x] Alerts and trip summaries as CSV (Trips → Export CSV, or Settings → Export: a zip with `trips.csv` and `alerts.csv`)
- [x] Full JSON backup of baselines and settings, with restore, so a phone reset doesn't wipe what the app learned (Settings: adapter + profile, baselines, finished car trips with summaries; restore merges). Backup verified on the phone; **restore not yet tried on the phone**

### History stays clean
- Codes and Mode 06 results go into Room only when the data comes from the car. Demo and replay reads show on screen only
- Rows the demo adapter wrote before v0.4 are removed at start (rows timed inside a `_sim` session log)

## Car test

Two trips; export both. Send back the CSVs and logs. Then replay one of the car logs on the phone (Connect → Replay) and check its trip shows the same distance and EV share as the original.
