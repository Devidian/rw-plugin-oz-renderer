# Runtime checks

Run `mvn -B clean package`, `scripts/verify-entrypoint-architecture.sh` and `scripts/verify-optional-oz.sh` with Java 25. Check that the distribution contains `OZMapRenderer/OZMapRenderer.jar`, `settings.default.json`, and the German and English catalogs.

On an authorized test server with compatible OZ Tools and OZ Admin Utils:

1. Open `/omr` as a regular player and as an administrator. The regular player should see general plugin information. The administrator should also see the administration entry and all four overlay tabs.
2. Save renderer, telemetry and publication settings. Reopen the overlay and check the values and status. Edit the active world JSON and verify that the change takes effect after a settings poll.
3. Join and leave with a player limit of zero. Refresh status and confirm the pause and resume delay. Check that already published tiles remain readable while rendering is paused.
4. Switch between all history ranges, change range while a query is in flight, then close, disconnect and reload. The overlay should show the selected period, distinguish zero measurements from gaps and retire stale UI.
5. Check native map metadata and a terrain and satellite tile through the documented prefix. Repeat with publication disabled and with rendering disabled to verify each control independently.
6. Check the hidden shortcut, personal opt-in, reload and erasure. Test the local map with HTTP off, cancel a source switch and verify the external URL survives confirmation.
