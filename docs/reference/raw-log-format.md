# Raw frame log format (v1)

Written by `RawFrameLog` (`transport/src/main/kotlin/.../transport/log/`). Read back by `RecordedSession` (`transport/.../replay/`), which `ReplayTransport` and `LogDecoder` (`obd/.../replay/`) use; anyone reading a shared log depends on this format too. Change it only with a version bump in the first header line.

## Files

- Directory: app-private `filesDir/logs/`
- One session per Connect press, until Disconnect. Reconnects inside a session stay in the same file (EV lines mark them).
- Name: `session_<yyyyMMdd_HHmmss>.log` in the phone's local time. A second session in the same second gets `_2`, `_3`, ….
- Rotation: when a file would pass 20 MB, the log continues in `session_<stamp>_part2.log`, `_part3.log`, …. Each part repeats the header block.
- Retention: the newest 50 sessions are kept; older ones are deleted when a new session opens.
- Sharing: Debug → Logs → share produces `session_<stamp>.zip` with every part.

## Header block

Lines starting with `# `:

```
# aqua-obd raw frame log v1
# session: session_20261209_191502
# app: com.example.obd_aqua 0.1.0-m1 (2)
# phone: OnePlus IN2017 (OnePlus8TMO)
# android: 13 (API 33), build ...
# adapter: OBDII AA:BB:CC:DD:EE:FF
# adapter profile: not probed (probe arrives in M2)
# protocol: unknown (see ATDPN in this log)
# format: <epoch_ms> <TX|RX|EV> <payload>; TX/RX escaped (\r \n \\ \xHH)
```

A later part adds ` part N` to the session line.

## Event lines

```
<epoch_ms> <TX|RX|EV> <payload>
```

- `epoch_ms`: wall-clock milliseconds when the line was written
- `TX`: bytes written to the adapter, logged **before** the write
- `RX`: bytes as they arrived from the socket, one line per read chunk. Chunk boundaries carry no meaning; a reply is often split across lines, and the `>` prompt may arrive alone.
- `EV`: plain-text events: transport state changes, socket attempts per method, connect attempts and retries, rejected commands, timeouts, terminal sequence start/end, session closed. CR/LF in EV text are written as `\r`/`\n`.

Lines are flushed one at a time, so a crash loses at most the line in progress.

## Escaping (TX and RX payloads)

| Byte | Written as |
| --- | --- |
| printable ASCII 0x20–0x7E except `\` | itself |
| `\` | `\\` |
| CR | `\r` |
| LF | `\n` |
| anything else | `\xHH` (uppercase hex) |

`FrameEscaping.unescape` reverses it exactly for all 256 byte values.

## Example

```
1765307702113 EV transport connecting
1765307702115 EV socket SECURE: connecting
1765307703320 EV socket SECURE: connected
1765307703321 EV transport connected (secure SPP)
1765307703402 EV terminal sequence start: M1 car test
1765307703403 TX ATZ\r
1765307703404 RX ATZ\r
1765307704390 RX \r\rELM327 v2.1\r\r>
1765307704402 TX ATI\r
1765307704460 RX ATI\rELM327 v2.1\r\r>
```

## Reading a log back

`RecordedSession.read(files)` turns a session (all parts, in order) into exchanges: each TX with every RX byte up to the next TX, the CAN header set by `ATSH` and whether headers were on (`ATH0`/`ATH1`, both reset by `ATZ`/`ATD`/`ATWS`). EV lines are kept separately.

- `ReplayTransport` answers the live app from these exchanges by time (see its KDoc).
- `LogDecoder.decode` decodes every catalog signal straight from them, without a session: the regression check for fixtures in `obd/src/test/resources/fixtures/`.
- A replay is itself logged as a new session tagged `_replay`, with `adapter: REPLAY of …` in the header.
