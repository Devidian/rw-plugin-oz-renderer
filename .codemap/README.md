# rw-plugin-oz-map-renderer
<!-- codemap-id: rw-plugin-oz-map-renderer -->

## Purpose

Generate and publish Rising World map tiles with per-world rendering budgets. The [plugin descriptor](../src/resources/plugin.yml) names [MapRenderer](../src/de/omegazirkel/risingworld/maprenderer/MapRenderer.java) as the sole listener.

## Modules

- [Runtime and administration](modules/runtime.md) — Lifecycle, game-thread player counts, settings, status and historical charts.
- [Optional integrations](modules/integrations.md) — Existing template adapters retained for independent OZ capabilities.

## Build and tests

The [Maven build](../pom.xml) produces the OZMapRenderer JAR and installation ZIP. See [runtime checks](../RUNTIME_TESTING.md).

## Dependencies

- `rw-plugin-oz-tools/shared-api` — provides the worker-side `MapDataBridge` and SQLite infrastructure. [Maven dependency](../pom.xml)
- `rw-plugin-oz-tools/ui-settings` — shared radial menu, scoped settings registration and overlay. [Runtime](../src/de/omegazirkel/risingworld/maprenderer/runtime/MapRendererPluginRuntime.java)
