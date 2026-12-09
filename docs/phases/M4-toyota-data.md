# M4 — Toyota data

**State:** Planned.

## Goal

Read Toyota hybrid data (HV battery blocks, current, temperatures, MG1/MG2, inverter) over mode 21, and build the discovery tools to verify every byte offset on this car.

## ECU addresses (request → response)

- `7DF` broadcast → standard OBD-II answers from `7E8` (engine) and others
- `7E0` → `7E8`: engine ECU (Toyota mode 21 local identifiers)
- `7E2` → `7EA`: hybrid control ECU. On the related Gen 3 Prius it also serves HV battery data, while the battery ECU at `7E3` is silent. Probe `7E3` anyway and record the result.

## Requirements

### Header switching
- [ ] `ATSH7E2` sets the request header; `ATCRA7EA` (if the profile says it works) filters replies
- [ ] If `ATCRA` is unsupported, keep headers on and filter by header in software
- [ ] Return to `ATSH7DF` with no filter for standard PIDs; the scheduler groups requests by ECU

### ISO-TP multi-frame reassembly
- [ ] With headers on, the clone prints one line per frame: first frame `10 LL …`, then consecutive frames `21 …`, `22 …`
- [ ] Reassemble by header and sequence number into one payload; check the declared length; drop the payload if a frame is missing
- [ ] Unit-test with recorded lines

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
- [ ] Scanner that sends every mode 21 identifier `2101`–`21FF` to `7E0` and `7E2` and saves the raw replies (mode 21 is read-only, so a sweep is safe)
- [ ] Run in three states: ignition on, READY with the engine idling, and driving
- [ ] Byte-grid view that highlights bytes that change between runs
- [ ] Purpose: find the engine ECU's per-cylinder misfire counters and confirm the hybrid offsets

### Hybrid screen
- [ ] 10 HV block voltages as bars with min/max marked, pack voltage, current, battery temperatures, MG1/MG2 speed, inverter temperature, live power-flow arrow
- [ ] Tap a block to see its history

## Car test

Discovery sweeps in the three states, then a drive. Confirm block voltages add up to the pack voltage, and current changes sign under regen. Mark verified signals `verified: true` only after this.

## Open questions this answers

Exact offsets for `2181 2187 2198 2161 2162`, current sign during regen, whether `7E3` answers, whether `7E0` mode 21 exposes per-cylinder misfires.
