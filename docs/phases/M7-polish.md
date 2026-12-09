# M7 — Polish

**State:** Planned.

## Goal

Make daily use pleasant: layouts, one-tap start, settings, backup, and good empty and error states.

## Requirements

### Dashboard layout
- [ ] Long-press to reorder or swap gauges; choose a layout preset

### Starting a session
A Bluetooth Classic adapter never connects on its own; the phone must open the socket.
- [ ] Quick Settings tile that starts the foreground service and connects
- [ ] Home-screen shortcut that does the same
- [ ] Optional: Activity Recognition "in vehicle" transition tries to connect automatically
- [ ] End the trip after 2 minutes without data (from M5)

### Settings screen
- [ ] Units (°C and km/h by default)
- [ ] Alert thresholds (Layer 1 defaults from M6)
- [ ] Poll tiers
- [ ] Auto-connect
- [ ] Keep screen on while driving

### Backup and restore
- [ ] Backup and restore of baselines and settings (JSON, from M5), reachable from Settings

### Empty and error states
- [ ] Every screen has a clear empty state and error state (no adapter picked, Bluetooth off, permission denied, adapter silent, no trips yet, learning in progress)

## Car test

General use; confirm the tile/shortcut start works from a locked phone.
