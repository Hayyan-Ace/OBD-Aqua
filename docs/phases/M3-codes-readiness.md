# M3 — Codes and readiness

**State:** Planned.

## Goal

Read every kind of fault code and the Mode 06 misfire counters, which are the earliest warning signs the ECU exposes.

## Requirements

### Fault codes
- [ ] `03` stored codes, `07` pending codes, `0A` permanent codes
- [ ] `02` freeze frame for the code that set the MIL
- [ ] `0101`: MIL status, DTC count and readiness monitors (a dedicated decoder for bytes B–D; the catalog has `mil_on` and `dtc_count` already)
- [ ] Decode the 2-byte DTC format (P/C/B/U + 4 hex digits); handle multi-frame replies when there are many codes
- [ ] Local P-code description table: generic `P0xxx` plus Toyota hybrid `P0Axx` and `P3xxx`; show the raw code when no description exists
- [ ] Persist each code read as a `DtcEvent` (time, code, type, freeze frame JSON); "new" means not seen before (`DtcEventDao.seenBefore`)
- [ ] Pending codes (`07`) get prominence: the ECU logs them on the first failed trip, before the check-engine light

### Clear codes
- [ ] Service `04` only from an explicit user action with a confirmation dialog (`ElmLink.send("04", clearCodesConfirmed = true)`); never from the terminal

### Mode 06 misfire counters (1NZ-FXE)
| Request | MID | TID 0B | TID 0C |
| --- | --- | --- | --- |
| `06A2` | Cylinder 1 | EWMA misfires over the last 10 drive cycles | Misfires in the last or current drive cycle |
| `06A3` | Cylinder 2 | same | same |
| `06A4` | Cylinder 3 | same | same |
| `06A5` | Cylinder 4 | same | same |

- [ ] Read `0600` first to see which MIDs exist
- [ ] On CAN each reply holds MID, TID, a unit-and-scaling byte, then value, min and max (2 bytes each); parse every TID record in the reply
- [ ] Poll every 30–60 s while driving and once at the end of each trip
- [ ] Counts rise before the ECU sets `P0301`–`P0304`: keep the history for the M6 misfire rule

### Health screen (first version)
- [ ] Codes (stored, pending, permanent) with freeze frame
- [ ] Readiness monitors
- [ ] Misfire counts per cylinder for this trip and the 10-cycle average

## Car test

Read codes and Mode 06 at idle, then again after a drive. Send back the log.

## Later phase (not M3)

Toyota's own DTC read on `7E2` and `7E3` for non-emission hybrid codes. Verify the request format in the car before enabling it.

## Open questions this answers

Whether Mode 06 `A2`–`A5` answer through this adapter on this ECU.
