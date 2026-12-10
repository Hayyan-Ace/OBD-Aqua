# M6 — Health engine

**State:** Built (v0.6.0-m6) and tested against the first car log and replays; **waiting on a week of car driving**. Layer 3 (engine-start signature) waits for verified MG1 values (M4).

Code: `:health` (pure Kotlin) holds the engine: `HealthEngine`, `rules/HardRules`, `baseline/` (`OperatingBin`, `BaselineSignals`, `BaselineModel`, `AnomalyDetector`), `trend/Trends`, `reference/ReferenceRanges` + `health/reference.json`, `HealthSettings`. The app runs it in `app/.../health/HealthMonitor.kt` (alerts to Room, notifications via `AlertNotifier`, bins saved every 10 s) and shows it on Health (Alerts, Baselines, Trends, Reference values) and the alert page (`AlertRoute`).

## Goal

Turn decoded data into early warnings: fixed rules, baselines learned per operating state, slow trends, and alerts that show their evidence. Runs in `:health` (pure Kotlin) on decoded samples.

## Hard prerequisite

Never feed a Toyota signal into Layer 2 baselines until it is marked `verified: true`. Baselines learned from wrongly decoded bytes are worse than none. Baselines should start from after the engine repair (open question 9).

## Requirements

### Layer 1: hard rules (active from the first drive)
| Rule | Default trigger | Severity |
| --- | --- | --- |
| New stored or permanent code | Any code not seen before | Critical if MIL on, else Warning |
| New pending code | Any `07` code | Warning (earliest sign) |
| Cylinder misfire | Mode 06 `0C` count for one cylinder rises by ≥ 5 within a trip, or one cylinder holds > 60% of all misfires | Warning; Critical if it repeats on the next trip |
| Coolant overheat | Above 105 °C for 10 s | Critical |
| Slow warm-up | Coolant under 70 °C after 15 min of engine running | Watch (thermostat) |
| 12 V auxiliary battery | Below 12.0 V with READY off, or below 13.0 V with READY on | Warning |
| HV block imbalance | Max − min block voltage > 0.6 V at rest, or > 1.2 V under load | Warning |
| HV battery temperature | Any sensor > 50 °C, or sensors more than 8 °C apart | Warning |

- [x] All thresholds live in settings with these defaults (block-imbalance and temperature defaults are starting points to tune from this car's data)

### Layer 2: learned baselines
- [x] Bin each sample by engine state (off, idling, driving), coolant band (cold, warm), RPM band (500 rpm steps), load band (20% steps) and speed band
- [x] Running statistics per signal per bin: Welford mean and variance (`RunningStats`), persisted in `baseline_bin`
- [x] Freeze bins after a set amount of data, then update slowly (EWMA) so wear still shows as drift
- [x] Score live values as z-scores against their bin; raise an anomaly only when |z| > 4 for ≥ 10 s across two or more samples
- [x] Hysteresis and a per-signal cooldown to avoid alert spam
- [x] Learning period: the first 10 drives or 5 h of engine-on time are learning only (Layer 1 still applies); UI shows learning progress per signal
- [x] "This is normal" on each anomaly alert folds the window into the baseline and widens the bin's tolerance (`RunningStats.merge`)
- [ ] Baseline first: long and short fuel trims, idle RPM standard deviation, MAF per engine revolution, timing advance at a given load, coolant warm-up slope, catalyst temperature, HV block spread, HV current vs pack voltage (internal-resistance proxy). **Partly:** fuel trims, MAF per revolution, timing (binned by load) and catalyst are learned; idle RPM spread is a Layer 4 trend; the coolant warm-up slope is not done; HV block spread is a Layer 1 rule and the internal-resistance proxy is a per-block Layer 4 trend (M4, `hv/BlockTrend`)

### Layer 3: engine-start signature (experimental, last, behind a setting)
- [ ] MG1 cranks the engine. For every start, record MG1 torque or speed and engine RPM until the RPM settles
- [ ] Store time to stable RPM and peak MG1 effort; compare against the last 20 starts at similar coolant temperature
- [ ] Watch level only until real data shows it is stable; depends on MG1 values being verified

### Layer 4: trends across trips
- [x] Once per trip, save a `trip_summary` row: misfire EWMA per cylinder, average warm LTFT, idle RPM deviation, block spread at rest, start signature, 12 V resting voltage
- [x] Health screen charts these over weeks; a Watch alert fires when a trend moves past 2 standard deviations of its own history

### Alerts
- [x] Four levels: Info, Watch, Warning, Critical. Warning and Critical post a system notification; Critical also plays a sound while driving
- [x] Each alert stores the signal, the bin, the expected range, the actual values and a 60 s sample window, so it can be opened later as a chart
- [x] Short, concrete text, e.g. "Cylinder 3: 14 misfires this trip (others: 0)"
- [x] State the limits in the UI: the app only sees what the ECUs measure; some mechanical failures show no data until severe; it reduces surprise but does not replace a compression test

## Order of work

Layer 1 → Layer 2 with learning progress → Layer 4 summaries and trend charts → alerts and notifications → "This is normal" → Layer 3 last.

## Car test

A week of normal driving, then review alerts and baselines together.

## Tests to add

Baseline statistics and binning, every Layer 1 rule, z-score persistence and hysteresis, learning-period gating, replay of fixture logs through the health engine.

## Notes from the build (2026-12-10)

- **Reference values** (`health/src/main/resources/health/reference.json`), each with its source and a confidence level (Toyota manual / Toyota, other engine or test condition / owner reports): thermostat opens 80–84 °C (Toyota 1NZ-FXE manual); warm coolant 80–100 °C; STFT+LTFT normal within +33/−30 % warm (Toyota; the rule warns at +25/−22 % for 60 s); LTFT within ±15 %; idle timing 8–12° BTDC and idle 950–1050 rpm in inspection mode (Toyota 2004 Prius manual); catalyst ~400–800 °C warm (owner reports; Toyota's P0420 test runs below 800 °C); 12 V with READY 13.5–14.7 V (owner reports); HV block spread ≤ 0.3 V at rest (owner reports; Toyota doesn't publish its P0A80 limit). Toyota publishes no HV battery temperature limit; the 50 °C default stays.
- **Extra Layer 1 rules** beyond the table, from those references: fuel trims near Toyota's limit (Watch) and catalyst above 900 °C for 30 s (Warning).
- **READY** isn't readable with standard PIDs: the car counts as READY when the engine ran or the car moved in the last 60 s.
- **Layer 2 signals now:** STFT, LTFT, timing, catalyst temperature and air per engine revolution (MAF ÷ RPM). Idle RPM spread is per trip (Layer 4). HV block spread and the internal-resistance proxy join when the M4 signals are verified (the rules are written and wait for `hv_block_v_*`, `hv_current`, `hv_battery_temp_*`).
- **Bins** only while the engine runs: `idle|warm|r1000|l20` or `drive|warm|r1500|l40|s40`. A bin is learned after 200 samples, then follows by EWMA (α 0.002) and skips samples beyond 3 σ so a developing fault isn't absorbed. Per-signal minimum σ (e.g. LTFT 1 %) stops a very steady bin from alerting on one step.
- **Anomaly:** |z| > 4 held 10 s over ≥ 2 samples, one direction; clears below 2.5 σ; Warning at 8 σ, else Watch; 30 min cooldown per signal. "This is normal" merges the window into the bin and widens it ×1.25 (Room v4: `baseline_bin.toleranceScale`).
- **Learning:** CAR trips only (never demo or replay). Replays are scored but don't learn; the demo is never scored against car baselines. Settings → Alerts and baselines → Restart learning sets the start (use it after the engine repair, open question 9).
- **Layer 4 fields:** warm LTFT, idle RPM spread, 12 V before READY (only when the trip began before READY), misfire EWMA per cylinder (needs Mode 06), HV spread at rest (M4).
- **Tests:** `HardRulesTest`, `BaselineTest`, `TrendsTest`, `CarFixtureHealthTest` (the first car log raises no Layer 1 alert; learning from it and scoring it again raises no anomaly; it sits inside the reference ranges).
- **Phone check:** v0.6.0-m6 migrated the phone's database to v4 with codes intact; a 30× replay of the car log recorded a trip, raised no alerts and taught no bins.
