# Renderer runtime and administration
<!-- codemap-id: rw-plugin-oz-map-renderer/runtime -->
## Responsibility

[MapRenderer](../../src/de/omegazirkel/risingworld/maprenderer/MapRenderer.java) delegates lifecycle and player events. [MapRendererRuntime](../../src/de/omegazirkel/risingworld/maprenderer/runtime/MapRendererRuntime.java) starts and closes the renderer, maintains the inclusive online-player count and watches the active world settings file.

[PluginSettings](../../src/de/omegazirkel/risingworld/maprenderer/PluginSettings.java) validates the settings supplied by the [default JSON](../../src/settings.default.json). [MapRendererPluginRuntime](../../src/de/omegazirkel/risingworld/maprenderer/runtime/MapRendererPluginRuntime.java) manages the Tools registrations.

[RendererAdminOverlays](../../src/de/omegazirkel/risingworld/maprenderer/ui/RendererAdminOverlays.java) owns the administrator overlays. The world-scoped [RendererAdminData](../../src/de/omegazirkel/risingworld/maprenderer/ui/RendererAdminData.java) contract exposes cached status and asynchronously queried, bounded history. The UI applies results on the game thread. The service supplies period summaries and valid percentiles.

## Source and tests

- [Settings validation](../../src-test/de/omegazirkel/risingworld/maprenderer/PluginSettingsTest.java)
- [Chart data and alignment](../../src-test/de/omegazirkel/risingworld/maprenderer/ui/RendererChartTest.java)
- [Standalone packaging smoke test](../../src-test/StandaloneSmoke.java)

## Worker and publication

[RendererService](../../src/de/omegazirkel/risingworld/maprenderer/RendererService.java) serializes [budget checks](../../src/de/omegazirkel/risingworld/maprenderer/worker/Budget.java), [source pulls](../../src/de/omegazirkel/risingworld/maprenderer/worker/Work.java), [PNG creation](../../src/de/omegazirkel/risingworld/maprenderer/render/TileRenderer.java), [durable ancestor updates](../../src/de/omegazirkel/risingworld/maprenderer/worker/Atlas.java) and [statistics](../../src/de/omegazirkel/risingworld/maprenderer/telemetry/Statistics.java). [Publication](../../src/de/omegazirkel/risingworld/maprenderer/http/Publication.java) serves only existing files on exact native routes. Local source versions are acknowledged after durable publication and parent scheduling.

- `rw-plugin-oz-admin-utils/map-export` — provider for local consumption through the shared Tools bridge.
