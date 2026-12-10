# M3 — Codes and readiness

**State:** Built and tested against the demo adapter (v0.3.0-m3). **Waiting on the car test**, which can be the same session as the M1/M2 test.

## Goal

Read every kind of fault code and the Mode 06 misfire counters, which are the earliest warning signs the ECU exposes.

## Requirements

### Fault codes
- [x] `03` stored codes, `07` pending codes, `0A` permanent codes, per answering ECU (`DiagnosticsReader.readCodes`). `NO DATA` counts as "no codes"; other errors are shown
- [x] `02` freeze frame for the code that set the MIL: `020200` names the code, the `02xx00` bitmaps say which PIDs were captured, then every catalog Mode 01 signal in it is read from that ECU (physical header) and decoded with the catalog formula
- [x] `0101`: MIL status, DTC count and readiness monitors (`Readiness`, spark and compression-ignition monitor names)
- [x] Decode the 2-byte DTC format (P/C/B/U + 4 hex digits); handle multi-frame replies when there are many codes (`DtcDecoder`; CAN count byte and the older 3-codes-per-frame padding both handled)
- [x] Local P-code description table: generic `P0xxx` plus Toyota hybrid `P0Axx` and `P3xxx`; show the raw code when no description exists. It's data: `obd/src/main/resources/dtc/descriptions.json`, 145 codes chosen for this engine and hybrid system (not the full SAE list). Unknown codes show their SAE J2012 category. Toyota `P3xxx` texts come from Prius-family service information and carry a caution note
- [x] Persist each code read as a `DtcEvent` (time, code, type, freeze frame JSON, and the ECU); "new" means not seen before (`DtcEventDao.firstSeen`). One row per code per session, not per read
- [x] Pending codes (`07`) get prominence: the ECU logs them on the first failed trip, before the check-engine light (first section on Health, amber, with a NEW badge)

### Clear codes
- [x] Service `04` only from an explicit user action with a confirmation dialog; never from the terminal. The one path is Health → Clear codes… → dialog → `DiagnosticsManager.clearCodes()` → `ElmSession.clearCodes(userConfirmed = true)` → `ElmLink.send("04", clearCodesConfirmed = true)`. The button only shows while connected and is disabled while the car moves. Codes are re-read afterwards

### Mode 06 misfire counters (1NZ-FXE)
| Request | MID | TID 0B | TID 0C |
| --- | --- | --- | --- |
| `06A2` | Cylinder 1 | EWMA misfires over the last 10 drive cycles | Misfires in the last or current drive cycle |
| `06A3` | Cylinder 2 | same | same |
| `06A4` | Cylinder 3 | same | same |
| `06A5` | Cylinder 4 | same | same |

- [x] Read `0600` first to see which MIDs exist (and `0620`… `06A0` while announced; once per session)
- [x] On CAN each reply holds MID, TID, a unit-and-scaling byte, then value, min and max (2 bytes each); parse every TID record in the reply (`Mode06.parse`; unit ids from 0x80 are signed)
- [x] Poll every 30–60 s while driving and once at the end of each trip. Read every 45 s while polling. The trip summary takes the trip's last read as its end-of-trip value (M5): by the time a trip is known to have ended (2 min without data) the adapter is usually gone, so a separate read at the end would rarely reach the car
- [x] Counts rise before the ECU sets `P0301`–`P0304`: keep the history for the M6 misfire rule (Room `mode06_result`, every record of every read; `Mode06Dao.history`)

### Health screen (first version)
- [x] Codes (stored, pending, permanent) with freeze frame
- [x] Readiness monitors
- [x] Misfire counts per cylinder for this trip and the 10-cycle average ("this cycle" is the ECU's drive cycle, TID 0C)

### When reads happen (as built)
- Once per session as soon as polling starts: all code types, readiness, freeze frame, supported Mode 06 MIDs, misfire counters
- Mode 06 misfires every 45 s; codes every 5 minutes; everything again on Health → Read now
- Each read writes an `EV diagnostics: …` line to the session log, so the car log shows what was read and when
- Reads share the adapter with the live poller through the session lock

### Database
- Schema v2: `dtc_event.ecu` column and the `mode06_result` table, with a real migration (`Migrations.MIGRATION_1_2`, SQL copied from the exported schema). Verified on the phone: v1 database upgraded in place

## Car test

Read codes and Mode 06 at idle, then again after a drive. Send back the log. In practice: the reads run by themselves on connect and every 45 s / 5 min, so the M1/M2 session covers it; tap Health → Read now at idle and again after the drive.

Look for in the log: `EV diagnostics: Mode 06 MIDs …` (does `7E8` list `A2`–`A5`?), the `misfires` lines, and the code lines.

**Don't clear codes on the car** unless there's a reason to: it resets readiness monitors and the Mode 06 history the M6 misfire rule will learn from.

## Later phase (not M3)

Toyota's own DTC read on `7E2` and `7E3` for non-emission hybrid codes. Verify the request format in the car before enabling it.

## Open questions this answers

Whether Mode 06 `A2`–`A5` answer through this adapter on this ECU.

**First answer (car log 2026-12-09):** `7E8` answers `0600` with an empty bitmap (`46 00 00 00 00 00`), so it announces no Mode 06 tests; likely a Japanese-market (JOBD) ECU. Since v0.5 the app asks `06A2`–`06A5` once directly when the bitmap is empty; the next log shows if they answer anyway. If not, the M6 misfire rule needs another source (Toyota service 21 on `7E0`, open question 6). Codes, pending codes and the freeze frame read fine (`P0443`). Permanent codes (`0A`) get no answer: not supported on this car.
