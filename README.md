# OZ Map Renderer

[Local map setup / Karteneinrichtung](SETUP.md)

OZ Map Renderer generates terrain and satellite map tiles for Rising World with per-world rendering and telemetry limits. Install OZ Tools 0.44.0 and OZ Admin Utils 0.20.0 before the renderer.

## Build

Use Java 25 and the bundled Rising World PluginAPI 0.9.4.5. Resolve an OZ Tools build with the `MapDataBridge` API, then run `mvn -B clean package`. The plugin folder is `dist/OZMapRenderer/` and the ZIP is `dist/OZMapRenderer-0.2.1.zip`.

## Administration

Open `/omr` or the OZ radial menu and choose **Map renderer administration**. Only server administrators can open this overlay.

- **Status** shows the current renderer state, effective limits, cached counters and the publication endpoint. Use **Refresh** to read the latest snapshot.
- **Settings** edits the active world's JSON settings. Settings saved in the overlay are reloaded immediately. The plugin also checks for external edits every two seconds.
- **Performance** shows measured history for the last hour, the last day or full retention. Use **Previous** and **Next** to page through charts on the same UTC time axis. Refresh requests a new snapshot.

Rendering starts disabled. Once enabled, the defaults permit up to five online players and 500 tiles per minute, with a 60-second resume delay. Existing explicit world settings take precedence. The optional worker CPU budget is disabled by default and measures the renderer worker only. Statistics default to 60-second buckets and seven days of retention.

Native HTTP publication defaults to disabled. The native metadata endpoint is `/plugins/oz---map-renderer/metadata.json`. The default map server ID is `oz-map`. Reload the plugin after changing the ID to regenerate its metadata.

See [runtime checks](RUNTIME_TESTING.md) and [CodeMap](.codemap/README.md).

## Enable a local map

1. Install OZ Tools 0.44.0, then OZ Admin Utils 0.20.0 and the renderer. Back up the world settings and source database. Keep an existing renderer in service until local coverage has been checked.
2. In Admin Utils enable general.localMapDataConsumerEnabled and reload plugins. This disables external map acknowledgements for this world. Local acknowledgements are stored separately. Disable automatic source cleanup during evaluation or switching, since pruning an acknowledged source can leave another renderer without a full seed. Previously pruned terrain requires recapture. Allow satellite capture only where appropriate.
3. Enable renderingEnabled when ready. Set maxOnlinePlayers to 0 for empty-server rendering only. Check the provider and last successful activity under /omr. The first eligible interval includes the resume delay. At most 16 base updates accumulate before all outstanding parents drain. The pending counter covers observed work and durable parents, not an exact scan of all upstream rows.
4. Only for publicly shareable maps, enable web.allowRoutes in Tools and publishMap in the renderer. The native endpoint permits anonymous reads and CORS. Individual exploration masks apply inside OZ Map. Anyone with direct web access can read the entire published terrain and satellite imagery. Disabling rendering keeps the endpoint available. Disable publication to withdraw it.
5. For the optional HTTP client, configure the OZ Map setting `mapTileUrl` as the game query HTTP origin plus /plugins/oz---map-renderer/ (including the trailing slash). A request for tile?path=8/-1/0.png uses world Z. Prefix the path with satellite/ for imagery. Metadata follows schema 6. The native server registers exact handler names, so both clients must support this query form.
6. For automatic Manager registration follow [Setup](SETUP.md#manager-only--nur-manager). For the legacy manual integration, advertise that directory as nativeMapUrl and set the stored map URL accordingly. On the Manager backend set MAP_NATIVE_ENDPOINTS to a JSON object mapping the actual Manager server ID to the exact absolute directory URL, and MAP_NATIVE_PUBLIC_ORIGIN to the public HTTPS origin of that API. The browser receives HTTPS tile URLs. Do not send credentials or disable TLS verification.

## Resource limits and recovery

Set tilesPerMinute from 1 to 1200. Monitor the performance tab before raising the limit. Actual throughput also depends on rendering time. Every attempted update reserves one slot including pyramid levels. The interval runs from one attempt start to the next. Slow attempts and pauses never build up credit. The rolling rate counts successful updates by start time. A join above the limit blocks the next unit. Each unit reads at most 16 pending entries per layer and processes one PNG. A failed operation backs off up to 60 seconds. Check logs for persistent bad sources. Worker CPU pacing uses current-thread CPU time for the last unit and adds proportional idle time. It excludes other threads and applies only if the JVM provides active thread CPU accounting. It cannot cap instantaneous or process-wide CPU.

The world-specific SQLite file tracks outstanding parents, output sizes and counters. Keep it together with the matching world directory. Completed files replace their predecessors atomically. The source remains pending until the PNG and parent responsibility are stored. A crash may replay a base tile. To roll back, quiesce source capture, drain the pending work, disable publication, restore external URLs and disable the Admin Utils local consumer, then reload. Retain the output directory and database together.

Statistics sample server gauges every five seconds. The interval is at least ten seconds. Retention is 1–365 days. Historic rates use measured bucket durations. P95 is the upper edge of the merged power-of-two nanosecond histogram. Request durations and bytes cover handler execution and prepared payloads, excluding wire time. Game-tick duration has no reliable native measurement and is left blank. Long histories combine sealed hourly aggregates with raw boundary buckets off the game thread. The UI displays at most 60 points. The active bucket appears after persistence. Statistics are purged in batches of 256 even when collection is disabled.

See [benchmark results](docs/benchmark.md) for codec and pixel checks.
