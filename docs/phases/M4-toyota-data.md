# M4 — Toyota data

**State:** Hybrid data works on the car (v0.7.0-m4, 2026-12-11). Blocks, pack voltage, current, MG1 and MG2 are verified; battery and inverter temperatures are not. Still open: the byte-grid discovery view and the engine ECU's per-cylinder misfire counters.

Code: `obd/src/main/resources/catalog/toyota_hybrid.json` (19 signals), `app/.../ui/screens/HybridScreen.kt`, dashboard HV current and power tiles, Debug → Terminal → **Mode 21 sweep** (`ConnectionManager.MODE21_SWEEP`), `LogDecoder` matching broadcast-logged requests. Fixture `car_20261211_000219` (a 13 min drive with hybrid data).

## Goal

Read Toyota hybrid data (HV battery blocks, current, temperatures, MG1/MG2, inverter) over mode 21, and build the discovery tools to verify every byte offset on this car.

## ECU addresses (request → response)

- `7DF` broadcast → standard OBD-II answers from `7E8` (engine) and others
- `7E0` → `7E8`: engine ECU (Toyota mode 21 local identifiers)
- `7E2` → `7EA`: hybrid control ECU. On the related Gen 3 Prius it also serves HV battery data, while the battery ECU at `7E3` is silent. Probe `7E3` anyway and record the result.

## Requirements

### Header switching
- [ ] `ATSH7E2` sets the request header; `ATCRA7EA` (if the profile says it works) filters replies
- [x] If `ATCRA` is unsupported, keep headers on and filter by header in software
- [ ] Return to `ATSH7DF` with no filter for standard PIDs; the scheduler groups requests by ECU

### ISO-TP multi-frame reassembly
- [x] With headers on, the clone prints one line per frame: first frame `10 LL …`, then consecutive frames `21 …`, `22 …`
- [x] Reassemble by header and sequence number into one payload; check the declared length; drop the payload if a frame is missing
- [x] Unit-test with recorded lines

### Hybrid catalog entries (all `verified: false`)
Sources differ on whether offsets count from the `61 xx` header or after it: confirm each against a raw log.

| Header | Request | Signal | Candidate formula | Source |
| --- | --- | --- | --- | --- |
| 7E2 | 2181 | 10 HV block voltages, bytes 0–19 | u16 × 79.99 / 65535 | toyotadash |
| 7E2 | 2181 | HV pack voltage, bytes 22–23 | u16 / 10 | toyotadash |
| 7E2 | 2187 | HV battery temperatures | u16 × 255.9 / 65535 − 50 °C | toyotadash |
| 7E2 | 2198 | HV current, bytes 0–1 | (u16 − 32768) / 100 A, positive = discharge | toyotadash |
| 7E2 | 2161, 2162 | MG1, MG2 speed, bytes 3–4 | u16 − 32768 rpm | toyotadash |
| 7E2 | 2171 | MG2 inverter temperature | A − 40 °C | PriusChat Gen 3 list |
| 7E2 | 218B | Battery cooling fan | A / 2 | PriusChat Gen 3 list |

The pack is reported as 10 blocks of 2 modules (20 × 7.2 V NiMH, 144 V nominal), matching the 20-byte block field. In the catalog formula language, `u16` at the offset is `(A*256+B)`.

### Discovery mode (Debug screen)
- [x] Scanner that sends every mode 21 identifier `2101`–`21FF` to `7E0` and `7E2` and saves the raw replies (mode 21 is read-only, so a sweep is safe)
- [ ] Run in three states: ignition on, READY with the engine idling, and driving
- [ ] Byte-grid view that highlights bytes that change between runs
- [ ] Purpose: find the engine ECU's per-cylinder misfire counters and confirm the hybrid offsets

### Hybrid screen
- [x] 10 HV block voltages as bars with min/max marked, pack voltage, current, battery temperatures, MG1/MG2 speed, inverter temperature, live power-flow arrow
- [x] Tap a block to see its history

## Car test

Discovery sweeps in the three states, then a drive. Confirm block voltages add up to the pack voltage, and current changes sign under regen. Mark verified signals `verified: true` only after this.

## Open questions this answers

Exact offsets for `2181 2187 2198 2161 2162`, current sign during regen, whether `7E3` answers, whether `7E0` mode 21 exposes per-cylinder misfires.

## Car test results (2026-12-10/11)

Logs: `session_20261210_235102` (addressing test and two Mode 21 sweeps, parked READY: engine idling and charging, then engine stopped) and `session_20261211_000219` (13 min drive: engine, mixed and 2 min electric-only).

- **The clone reaches the hybrid ECU.** It ignores `ATSH`, `ATCRA`, `ATCF`/`ATCM` (all said OK, all replies still came through), but the hybrid ECU answers **broadcast** service 21: `7EA` replies, and `7E8` says `7F 21 12` to identifiers it doesn't know. The software filter by reply header does the rest. Its flow control works for 4-frame replies.
- **The clone sometimes drops a frame** (the `21` frame of `7E8`'s `2101`): reassembly drops that ECU's message and keeps the other's (test `car log - a frame the clone dropped…`).
- **Offsets count after the `61 xx` echo** (toyotadash's convention).
- **No `7E3` battery ECU:** no `7EB` reply to any broadcast identifier (open question 8). `ATSH7E3` can't be sent physically with this clone.
- **Sweep, parked:** `7EA` answers about 60 identifiers (`2101 2106 2120 2121 2125 2126 2128 2132–2136 213E 213F 2140 2141 2144 2146 2160–2162 2167 2168 2170 2171 2174 2175 2178 2179 217C 217D 2180 2181 2187 218A 218E 2192 2195 2198 219B 21A0–21A3 21A6 21C0–21C2 21D1 21E0–21E3`), `7E8` about 45. `21C1`/`21C2` carry the model code `NHP1#  P510`. No `218B` (battery fan).

| Signal | Decode | Evidence | Verified |
| --- | --- | --- | --- |
| 10 blocks (`2181` bytes 0–19) | u16 × 79.99 / 65535 V | sum = pack voltage: 168.4 vs 169.0 V charging, 157.8 vs 158.0 V at rest | yes |
| Pack voltage (`2181` bytes 22–23) | u16 / 10 V | as above; bytes 20–21 unknown | yes |
| Current (`2198` bytes 0–1) | (u16 − 32768) / 100 A, **positive = discharge** | −29.3 A engine charging, +3.4 A at rest; +47.9 A driving electric; negative in 29 of 33 readings slowing with the engine off (regen) | yes |
| MG1 (`2161` bytes 3–4) | u16 − 32768 rpm | MG1 = 3.612 × engine − 0.990 × MG2 over 180 readings, median error 1 rpm: ring/sun 2.61 (78/30) and motor reduction 2.64 (P410: 2.636, [EVS-24](https://citelec.vub.ac.be/EVS24/files/proceedings/EVS-24-740055.pdf)) | yes |
| MG2 (`2162` bytes 3–4) | u16 − 32768 rpm | ~76 rpm per km/h; negative while reversing | yes |
| Battery temps (`2187`) | u16 × 255.9 / 65535 − 50 °C | 23.5 / 36.7 / 40.5 / 37.1 °C parked; the first follows the air, taken as the cooling-air intake (`hv_battery_intake_temp`, outside the cell rules) | no |
| MG2 inverter (`2171` byte 0) | A − 40 °C | 28–33 °C | no |

- **Pack on the drive:** block spread median 0.24 V at rest (max 0.69 V for moments), 0.41 V under load (max 1.10 V). Which block is lowest depends on the current: parked at rest block 5 (98 % of readings in the parked session, about 50 mV under the average, i.e. charge imbalance), driving on the battery block 3 (84 %), charging block 6, and block 3 is then the *highest*. Fitting each block's offset from the pack average against current gives block 3 **+6.7 mΩ** over the average (all others within ±3 mΩ): the first sign of higher internal resistance, from one drive. Now a per-trip trend (below).

## Block resistance trend (v0.7.1)

- `health/.../hv/BlockResistance.kt` (inside `TripStats`): pairs each `2181` block set with the nearest `2198` current within 0.8 s, and fits each block's offset from the pack average against current. Slope = resistance above (+) or below (−) the average block, in mΩ; intercept = rest offset (charge imbalance). Needs ≥ 30 pairs, both charging and discharging by ≥ 10 A, current σ ≥ 8 A. It also gives the trip's median spread at rest (`trip_summary.hvBlockSpreadRestV`, now filled).
- Stored per trip and block in `hv_block_trip` (Room v5, `MIGRATION_4_5`), also in backups. Trips recorded before v0.7.1 are filled in once from their samples at app start.
- `health/.../hv/BlockTrend.kt`: Watch alert (`hv_block_resistance`) when the average of the last 3 car trips is above the earlier trips' average (≥ 5 trips) by more than 3 mΩ (Settings) or 2 σ, and each of the 3 is above it. Reported once per rise, not after every trip. A steady offset is the block's own normal; one odd trip is not a rise.
- Hybrid screen: "Block resistance" card (this drive, live every 5 s; usual over earlier car trips), also shown when not connected.
- On this car: block 3 +7.4 mΩ on the drive (490 pairs), +3.6 mΩ in the parked session (61 pairs, engine charging then rest); all other blocks within ±3.2 mΩ in both. No Layer 1 alert (the 10 s hold filters the moments where current and blocks are read a second apart).
- **Throughput** stays ~10 req/s; with 4 hybrid requests at 1 Hz, speed and RPM drop to ~1.4 Hz each.
- **Still to find:** per-cylinder misfire counters in the engine ECU's mode 21 (open question 6): sweep it with the engine running and with a known misfire; the byte-grid view would help. Mode 21 sweeps while driving.
