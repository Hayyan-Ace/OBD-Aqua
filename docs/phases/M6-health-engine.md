# M6 — Health engine

**State:** Planned.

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

- [ ] All thresholds live in settings with these defaults (block-imbalance and temperature defaults are starting points to tune from this car's data)

### Layer 2: learned baselines
- [ ] Bin each sample by engine state (off, idling, driving), coolant band (cold, warm), RPM band (500 rpm steps), load band (20% steps) and speed band
- [ ] Running statistics per signal per bin: Welford mean and variance (`RunningStats`), persisted in `baseline_bin`
- [ ] Freeze bins after a set amount of data, then update slowly (EWMA) so wear still shows as drift
- [ ] Score live values as z-scores against their bin; raise an anomaly only when |z| > 4 for ≥ 10 s across two or more samples
- [ ] Hysteresis and a per-signal cooldown to avoid alert spam
- [ ] Learning period: the first 10 drives or 5 h of engine-on time are learning only (Layer 1 still applies); UI shows learning progress per signal
- [ ] "This is normal" on each anomaly alert folds the window into the baseline and widens the bin's tolerance (`RunningStats.merge`)
- [ ] Baseline first: long and short fuel trims, idle RPM standard deviation, MAF per engine revolution, timing advance at a given load, coolant warm-up slope, catalyst temperature, HV block spread, HV current vs pack voltage (internal-resistance proxy)

### Layer 3: engine-start signature (experimental, last, behind a setting)
- [ ] MG1 cranks the engine. For every start, record MG1 torque or speed and engine RPM until the RPM settles
- [ ] Store time to stable RPM and peak MG1 effort; compare against the last 20 starts at similar coolant temperature
- [ ] Watch level only until real data shows it is stable; depends on MG1 values being verified

### Layer 4: trends across trips
- [ ] Once per trip, save a `trip_summary` row: misfire EWMA per cylinder, average warm LTFT, idle RPM deviation, block spread at rest, start signature, 12 V resting voltage
- [ ] Health screen charts these over weeks; a Watch alert fires when a trend moves past 2 standard deviations of its own history

### Alerts
- [ ] Four levels: Info, Watch, Warning, Critical. Warning and Critical post a system notification; Critical also plays a sound while driving
- [ ] Each alert stores the signal, the bin, the expected range, the actual values and a 60 s sample window, so it can be opened later as a chart
- [ ] Short, concrete text, e.g. "Cylinder 3: 14 misfires this trip (others: 0)"
- [ ] State the limits in the UI: the app only sees what the ECUs measure; some mechanical failures show no data until severe; it reduces surprise but does not replace a compression test

## Order of work

Layer 1 → Layer 2 with learning progress → Layer 4 summaries and trend charts → alerts and notifications → "This is normal" → Layer 3 last.

## Car test

A week of normal driving, then review alerts and baselines together.

## Tests to add

Baseline statistics and binning, every Layer 1 rule, z-score persistence and hysteresis, learning-period gating, replay of fixture logs through the health engine.
