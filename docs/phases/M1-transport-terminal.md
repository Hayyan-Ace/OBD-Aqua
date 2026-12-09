# M1 — Transport and terminal

**State:** Built and installed on the phone (commit `4e9944e`, icon `28c896f`). **Waiting on the car test.**

## Goal

Connect to the ELM327 clone over Bluetooth Classic, log every byte, and give the developer a terminal to talk to it, so the first car log answers the basic adapter questions.

## Requirements

### Connecting
- [x] List bonded devices (needs the `BLUETOOTH_CONNECT` runtime permission); user picks one; MAC address remembered (DataStore)
- [x] No scanning: the adapter is already paired
- [x] Cancel discovery, then `createRfcommSocketToServiceRecord` with SPP UUID `00001101-0000-1000-8000-00805F9B34FB`
- [x] Fallbacks: `createInsecureRfcommSocketToServiceRecord`, then reflection `createRfcommSocket(1)`
- [x] Log which method worked and try it first next time
- [x] On disconnect, retry with backoff 1, 2, 5, 10 s (until the user taps Disconnect; the foreground service arrives in M2)

### Raw frame log
- [x] One file per session `session_<yyyyMMdd_HHmmss>.log` in app-private storage (`filesDir/logs`)
- [x] Rotated at 20 MB; last 50 sessions kept
- [x] One line per event: `<epoch_ms> <TX|RX|EV> <payload>`; EV lines for connects, errors, socket attempts
- [x] Header block: app version, phone model, Android version, adapter, protocol (adapter profile placeholder until M2)
- [x] Every byte logged before any parsing (`LoggingTransport`)

### Terminal and policy
- [x] Debug terminal: type a command, see the reply (echo, NUL and `SEARCHING...` stripped), timing and outcome
- [x] Service allowlist enforced for terminal commands (`ElmLink` checks `ServicePolicy` before writing)
- [x] One-tap "Run M1 test" sequence
- [x] Live frame log view

### Sharing
- [x] Share any session as a zip through the Android share sheet (FileProvider, `cache/share/`)

## What was built

| Piece | Where |
| --- | --- |
| `FrameEscaping`, `RawFrameLog`, `SessionLogStore`, `LoggingTransport` | `:transport` `log/` |
| `FakeTransport` test fixture | `transport/src/testFixtures` |
| `ElmLink`, `ElmReply` | `:elm` |
| `SocketMethod`, `BluetoothSppTransport`, `AdapterPrefs` | `:app` `bluetooth/` |
| `ConnectionManager`, `LogSharing` | `:app` `session/` |
| Connect screen; Debug screen (Terminal, Frames, Logs, Catalog tabs) | `:app` `ui/screens/` |
| Adaptive app icon (drop + pulse) | `app/src/main/res/drawable`, `mipmap-anydpi-v26` |

Tests: 99 JVM tests (escaping round trip for all 256 bytes, rotation, pruning, zip, TX-before-write ordering, prompt framing across chunks, timeout interrupt, policy rejection, stale-byte drop, serialised sends).

## Car test (developer)

M2 and M3 are built too, so one session in the car covers all three milestones.

1. Plug the adapter in; ignition on or READY.
2. App → Bluetooth icon → grant permission → pick the adapter (the phone already has one paired as "OBDII", `01:23:45:67:89:BA`) → **Connect**. Allow notifications if asked (the session notification).
3. Wait for the dashboard strip to say **Live**. On the first connect the app initialises the adapter, wakes the bus, probes the adapter and reads the supported PIDs, all logged.
4. Debug → Terminal → **Run M1 test**: `ATZ ATI AT@1 ATRV ATSP0 0100 ATDPN`. Polling pauses while it runs, then the session re-initialises.
5. Open **Health** at idle (M3): codes, readiness and Mode 06 read by themselves; tap **Read now** if they haven't. Don't clear codes.
6. Drive about 10 minutes with the dashboard open (M2 car test). The screen can go off.
7. After the drive, Health → **Read now** once more (M3).
8. Debug → Logs → share the newest session zip and send it back.
9. If it won't connect, share the log anyway: it records each socket method tried and why it failed.

## Car test results

_Not run yet. Fill in from the log:_

| Question | Answer | Log |
| --- | --- | --- |
| Socket method that worked | | |
| `ATI` / `AT@1` firmware strings | | |
| `ATRV` voltage (ignition on / READY) | | |
| `0100` reply (supported PIDs 01–20) and timing | | |
| `ATDPN` protocol | | |
| Anything rejected with `?` | | |
| Drops or reconnects | | |
| Probe results (`EV probe` lines), `ATCRA` support | | |
| ECUs answering `0100` and their PIDs (`EV supported PIDs`) | | |
| Requests per second while polling | | |
| Codes (stored, pending, permanent) and readiness | | |
| Mode 06 MIDs from `7E8`; do `A2`–`A5` answer? | | |

## Deviations from the spec

- `BluetoothSppTransport` is in `:app` (needs Android); `:transport` stays pure Kotlin.
- Terminal OBD requests wait up to 10 s, not 1.5 s, for the protocol search after `ATSP0`. AT commands use the spec timeouts.
