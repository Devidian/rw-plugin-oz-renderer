# History

## 0.2.1 (2026-12-27)

- Show the map path or configured URL without querying the public IP, preventing IP lookup exceptions in the admin panel and Manager setup.

## 0.2.0 (2026-12-26)

- Add a personal opt-in shortcut, guided local setup and worker-side checks for existing tiles.
- Enable opt-in public Manager registration and verify an existing terrain tile.

## 0.1.0 (2026-12-25)

- Generate terrain, satellite and overview PNGs from versioned Admin Utils data through OZ Tools. Track pending work in SQLite and optionally serve the maps over native HTTP.
- Provide per-world settings, localized administration through /omr and the radial menu, and historical performance charts. Keep standalone commands and JSON settings available without shared UI.
- Start with rendering disabled. Once enabled, allow up to five online players and 500 tile attempts per minute by default. Support up to 1,200 attempts per minute with a single worker, start-to-start pacing and separate CPU rest.
