# M5 — Trips, replay and export

**State:** Planned.

## Goal

Record trips into Room, replay any session log through the whole app (on the phone and in tests), and export data.

## Before starting

- Decide the final application ID with the developer. Changing it after this milestone means a new app and lost data. (`com.example.obd_aqua` is the template default.)

## Requirements

### Trips
- [ ] Trip starts with the first data; ends after 2 minutes without data
- [ ] `Trip` row: start, end, distance, duration, summary statistics (EV share, average consumption estimate, alert count)
- [ ] Trips screen: list with distance, duration, EV share, average consumption estimate, alert count; open a trip for charts; export CSV

### Samples in Room
- [ ] `Sample (tripId, timestamp, signalId, value)` in long format, inserted in batches every 1–2 s
- [ ] Handle the composite primary key `(tripId, signalId, timestampMs)`: use IGNORE/REPLACE or dedupe so two readings in the same millisecond don't fail the batch

### Replay
- [ ] `ReplayTransport` (pure Kotlin, `:transport`): reads a session log and answers each TX with the recorded RX, at recorded or accelerated timing
- [ ] Parse the log with `FrameEscaping.unescape` (exact byte round trip) and handle `_partN` files
- [ ] The whole app (dashboard, health engine, trips) runs against a replayed log, on the phone and in unit tests
- [ ] Recorded logs from M1–M4 go into `src/test/resources/fixtures/` as regression tests: each must decode to the same values after every change

### Charts
- [ ] Pick one: Vico or a small custom Canvas chart, and keep it

### Export
- [ ] Per trip, wide CSV: one row per second, one column per signal, units in the header
- [ ] Alerts and trip summaries as CSV
- [ ] Full JSON backup of baselines and settings, with restore, so a phone reset doesn't wipe what the app learned

## Car test

Two trips; export both. Send back the CSVs and logs.
