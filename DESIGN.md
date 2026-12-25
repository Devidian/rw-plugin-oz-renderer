# Design

`MapRenderer` is the sole Rising World listener. The runtime owns the service, feeds it the player count on the game thread and retires the service and Tools registrations on disable. The feature starts when OZ Tools is installed. The inherited standalone commands and welcome message remain as an informational fallback.

`PluginSettings` retains the template's per-world JSON files and shared Tools editor. Renderer limits and statistics settings are validated on both admin edits and file reload. The inherited dummy secret was replaced with renderer and publication settings. The existing per-player data and settings panels provide empty states because the plugin stores world configuration and aggregate telemetry.

The admin overlay reads cached status through `RendererAdminData`. The service owns the asynchronous query, time-bucket rollups and exact period summaries. The overlay displays at most 60 points per metric, with visible gaps for missing samples.
