# M0 — Scaffold

**State:** Done (commit `8055b1a`, 2026-12-09). **Car test:** none.

## Goal

A building multi-module project with the shell of every layer, so later milestones only add features.

## Requirements

- [x] Gradle modules `:transport :elm :obd :health :data :app` with dependencies pointing down only (see `CLAUDE.md` → Architecture)
- [x] `:transport :elm :obd :health` are pure Kotlin (JVM 17) and testable without a device
- [x] Hilt wired: `@HiltAndroidApp`, `@AndroidEntryPoint`, `DataModule`, `AppModule`
- [x] Compose shell, Material 3, dark theme first; bottom bar Dashboard / Hybrid / Health / Trips; top bar Connect / Debug / Settings
- [x] Room schema v1: `trip`, `sample`, `alert`, `baseline_bin`, `trip_summary`, `dtc_event`, schema exported to `data/schemas/`
- [x] Signal catalog JSON with the standard Mode 01 PIDs from the spec (15 signals, all `verified: false`)
- [x] Local unit tests, no CI
- [x] minSdk 31, compile and target SDK 37

## What was built

- `ObdTransport` and `TransportState` (`:transport`)
- `ServicePolicy`, the read-only allowlist (`:elm`). The spec lists it under M1; it was pulled forward because it's a codebase rule.
- `SignalCatalog`, `SignalDefinition`, `PollTier`, `Formula` (`:obd`); `DtcType`
- `RunningStats` (Welford, with merge and z-score) and `AlertLevel` (`:health`)
- Room entities and DAOs (`:data`)
- Debug screen listing the catalog; Trips screen reading Room (proves the Hilt and Room wiring on the phone)

## Tests

77 JVM tests at the end of M0: allowlist, formula parser, catalog load and known-reply decodes, Welford accuracy and merge.

## Notes

- Toolchain pins (Kotlin 2.4.21, Compose BOM 2026.09.00) and why: see `CLAUDE.md` → Important decisions.
