# Renderer acceptance

The renderer owns the worker, publication and UI. Tools supplies the bridge, Admin Utils owns source retention and acknowledgements. OZ Map and Manager consume published files. Preserve game responsiveness and existing external URLs. Keep publication off for private worlds. For rollback follow the source handover and database instructions in the [administrator guide](../../README.md).

## Measurements and limitations

Development measurements used an AMD EPYC-Milan virtual CPU, Java 25.0.4 and an empty server. Container CPU is percent of a single core, with unrelated game and plugin work included. The initial 65-second Docker sample averaged about 20.0% with a 94.4% peak. It includes repeated display samples. After installation, readings used cgroup CPU and I/O deltas plus one loopback query per second. Memory includes page cache. The query measures the server information endpoint. It does not measure game ticks or tile latency.

| Scenario | Seconds | CPU % | Memory MiB start → end | I/O bytes | Query P95 ms |
| --- | ---: | ---: | ---: | ---: | ---: |
| Rendering and statistics off | 60 | 23.83 | 829 → 831 | 851968 | 1.97 |
| Statistics only, 10 s buckets | 60 | 21.07 | 832 → 794 | 933888 | 1.86 |
| Provider unavailable | 30 | 20.29 | 786 → 768 | 495616 | 1.96 |

These short observations were taken before the final worker and event registration changes. No overhead conclusion follows from different instrumentation, startup effects or a single run. Repeat with matching instrumentation, five-minute warm-up, three ten-minute runs per case and the same world snapshot. Provisional stop thresholds for the repeat are a sustained rise over the paired median baseline of 3 CPU percentage points for statistics alone or 5 points at default rendering, and server query P95 above 5 ms or twice the matched baseline, whichever is greater. Stop on lost versions, premature acknowledgements, any post-pause new work, sustained heap growth after GC, or more than 60 default PNG starts per rolling minute. Record matched heap, GC, I/O, allocation, thread activity and query data. Use a one-hour steady run to check storage and TTL growth. No reliable game tick measurement has been established.

## Matrix

- [x] 1–3 and 13 sampled without plugin, with settings disabled, statistics only, and provider missing. Repeat for acceptance.
- [ ] 4–8 on the game server. Start a backlog on an empty world. Connect during an active tile. Allow only that unit to finish, verify no new work and check the last published PNG. Leave, reconnect during the 60-second delay and verify it starts over. Repeat with a limit of one and one player. Check administrator-only status, edits, reload and chart gaps in each range.
- [ ] 9–10 repeat the concurrent HTTP workload with publication authorized, rendering active and paused, then run sustained telemetry. Verify native PNG, metadata, 304, oversized or malformed requests, CORS and HTTPS in Manager. Check OZ Map masking and adjacent negative coordinates in game.
- [ ] 11 restart and reload the game while ancestors are pending. Compare version, size and output before and after.
- [x] 12 and 14 local tests cover concurrent supersession, broken inputs, metadata failure, retries and reopening with parents outstanding.
- [x] 15 local SQLite tests cover retention reduction, bounded expiry and missing measurements. Verify a live retention cycle separately.
- [x] 16 external contracts checked using the reference renderer, OZ Map tests and Manager fixtures. Repeat against a live external provider after switching back.

The local HTTP test used synthetic terrain and satellite source images, real publication callbacks, an in-memory game event and a loopback test transport. OZ Map decoded the expected RGBA pixel. The Manager backend performed 200 pairs of 200 and conditional 304 reads across both layers at zoom 8 and 0, four requests in parallel. P95 for a pair was 12.87 ms. This excludes native game transport, the browser and the public network.

After the Java 25 Maven build, run `bash benchmark/worker.sh` with JAVA_HOME set. The test registry and synthetic source exercise the real single worker with a fixed heap, a default probe ceiling of 600 tiles per minute (use `bash benchmark/worker.sh 1200` for the maximum) and a two-second delay. The simulated player count changes from zero to one during rendering, back to zero and then to one with a limit of one. This checks scheduling independently of native player events.

The 192 MiB local heap run observed pause status after 36.33 ms and resumed after 2507.74 ms with a 2000 ms minimum. The last rolling minute contained 577 PNGs. Persisted complete intervals covered 356 terrain and 264 parent PNGs, 2577 ms worker CPU, 4.23 ms mean, 8.39 ms approximate P95 upper bound, 104.18 ms maximum, five JVM collections taking 16 ms and zero retries or processing errors. The last partial interval was still in memory at query time. This synthetic run includes neither game-thread latency nor satellite capture.

## Private integration on the game server

The initial source database contained 9,783 terrain rows and 282 satellite revisions. With public publication off and automatic source deletion temporarily disabled, an early run stalled on two missing PNGs after 19 satellite acknowledgements. The remaining 261 satellite files passed their stored digest checks. A successful terrain task reset the global retry delay. Admin Utils now defers unavailable satellite revisions in connection-local SQLite storage for 60 seconds. A new revision is eligible immediately. The renderer can spend the same slot on terrain or pyramid work. Deferred observations count as processing errors. Missing data is never synthesized or acknowledged.

Before the corrective restart, rendering was switched off and the persisted state recorded. The entire state matched after restart, including 12 outstanding parents. All 12 PNGs were replaced after resumption. Local acknowledgements progressed beyond the missing rows and the external terrain acknowledgement count remained 22. During startup with publication off, 40 requests in groups of four returned 404 (P95 4.45 ms). The persisted bucket counted all 40 rejected requests. This test protects privacy and does not establish successful native image delivery.

Two successive private 65-second runs used the corrected builds and a player limit of zero. The test read the SQLite last-success timestamp five times per second while sampling the game information endpoint once per second. The first interval includes recovery of the queued ancestors. The default global ceiling was 60 tiles per minute.

| Window | Players | Updates | Shortest gap | CPU % | Memory MiB | I/O bytes | Game query P95 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Recovery | 0 | 64 | 1007 ms | 23.82 | 906 → 934 | 5791744 | 1.96 ms |
| Following interval | 0 | 64 | 1007 ms | 21.67 | 934 → 943 | 5513216 | 1.89 ms |

The first two completed active telemetry buckets reported 60 and 59 PNGs, 466 and 381 ms worker CPU, 8 and 4 ms GC, and two deferred reads per bucket. The unavailable files stayed pending. At a later checkpoint 190 indexed PNG sizes matched disk, SQLite quick_check returned ok, and the provider recorded 178 local terrain and 36 satellite acknowledgements. A second 40-request check during active rendering returned 404 for every request with publication disabled, P95 6.50 ms. The two short runs do not establish long-term memory stability or interactive acceptance.

## Interactive check at 600 tiles per minute

With one player online and the inclusive limit raised to one, 55 consecutive active intervals covered 552.548 seconds and 5,154 PNGs (559.7/min). Worker CPU was 29.198 seconds, about 5.3% of one core. JVM GC time totaled 371 ms. The tester reported no perceptible gameplay impact. No game-thread timing was available. All 18 processing error observations are consistent with the two outstanding satellite revisions whose source files are missing. The aggregates do not identify individual errors.

The in-game history view displayed measurements, but the second and third plot surfaces drifted below their labels by one and two plot heights respectively. The surfaces now use absolute positioning like the labels. Recheck all three rows and the legend after reload, especially page 3 of the 24-hour view. Check the renderer icon in both themes.

## Higher rate ceiling

The new defaults disable rendering and set an inclusive five-player limit and 500 PNGs/min. Existing world values take precedence. Before the pacing optimization, at 1,200/min the scheduler waited 50 ms from completion. A local WorkerProbe run with both 600 settings and the assertion raised to 1,200 reported 754 PNGs in the final rolling minute. The completed buckets contained 450 terrain and 336 parent outputs, with 29.45 ms mean elapsed time and 5.61 ms worker CPU per output. There were no processing errors. This synthetic run does not measure live server capacity. Measure scheduling, file and database latency separately before considering parallel workers.

## Start-to-start pacing comparison

On 2026-12-25 two local Java 25 WorkerProbe runs used one worker, synthetic terrain, a 192 MiB heap and a ceiling of 1,200/min. Temporary benchmark-only timers measured wall time and current-thread CPU around the same calls in both runs. The final rolling minute rose from 764 to 1,145 successful PNGs (+49.9%). Both runs reported zero errors and retries. The new run paused within 78 ms and produced its first success 2.61 s after eligibility returned with a two-second delay.

| Mean per call in ms | Previous wall | New wall | New worker CPU |
| --- | ---: | ---: | ---: |
| Terrain including PNG write | 3.74 | 3.41 | 3.38 |
| Parent including PNG write | 4.34 | 3.86 | 3.83 |
| PNG encoding and atomic file write | 2.58 | 2.36 | 2.36 |
| Atlas completion including commit and publication | 24.50 | 29.15 | 1.54 |
| SQLite commit | 23.31 | 28.18 | 0.58 |
| Metadata publication | 0.44 | 0.37 | 0.37 |

Rows overlap. Time off CPU includes scheduling and possible storage waits. The synthetic source excludes live provider latency and satellite data. Repeat on Development with pending work at 600/min before raising the limit. Check player responsiveness, worker CPU and GC. Keep SQLite durability and one worker while evaluating the live bottleneck.
