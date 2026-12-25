# Renderkern und PNG-Benchmark

## Aufgabe und Schnittstelle

Der Renderkern erzeugt die Terrain- und Satelliten-PNGs für Schema 6. Er arbeitet synchron in einem vom Aufrufer vorgegebenen Weltverzeichnis. Eine Kachel hat 256 × 256 Pixel. Auf Zoom 8 belegt jeder 32 × 32 Blöcke große Quellchunk ein 128 × 128 Pixel großes Viertel. Kacheln werden als `{zoom}/{x}/{z}.png` beziehungsweise `satellite/{zoom}/{x}/{z}.png` abgelegt. Das letzte Pfadsegment ist Welt-Z. Die Bildzeilen laufen in Gegenrichtung. Die Zuordnung nutzt auch bei negativen Weltkoordinaten Ganzzahldivision zur nächstkleineren Zahl. Leaflet verwendet deshalb `backendZ = -leafletY - 1`.

`TileRenderer(Path worldRoot)` bietet folgende Operationen. Die Klassen liegen in `de.omegazirkel.risingworld.maprenderer.render`.

| Operation | Verantwortung |
| --- | --- |
| `TileKey.forChunk(TileKey.Layer, chunkX, chunkZ)` | Liefert den Schlüssel der Basiskachel für `TERRAIN` oder `SATELLITE`. |
| `renderTerrain(TileKey, List<TileRenderer.TerrainChunk>)` | Akzeptiert ein bis vier verschiedene Chunks der Kachel. Jeder Chunk enthält 1.024 Float32-LE-Höhen und 1.024 vorzeichenlose Texturbytes in Z-Major-Reihenfolge. |
| `renderSatellite(TileKey, List<TileRenderer.SatelliteChunk>)` | Akzeptiert ein bis vier verschiedene Chunks der Kachel. Ein Quell-PNG ist nordorientiert, hat eine der Kantenlängen 64, 128, 256, 512 und 1024 und ist maximal 8 MiB groß. |
| `TileKey.affectedParents(Collection<TileKey>)` | Dedupliziert die Eltern einer begrenzten Liste von Basiskacheln je Ebene und liefert sie von Zoom 7 bis 0. |
| `renderParent(TileKey)` | Ersetzt eine Elternkachel aus den bis zu vier direkten Kindern auf der nächsthöheren Zoomstufe. |

Beide Chunk-Records akzeptieren `byte[]` oder `ByteBuffer`. Bei Puffern zählt der Bereich zwischen Position und Limit. Der Renderkern übernimmt einen schreibgeschützten Sichtbereich ohne Kopie und verändert die Position des Aufrufers nicht. Der Aufrufer hält den Speicher unverändert. Damit kann der Worker die Daten aus der lokalen `MapDataBridge` direkt übergeben.

Ein Welt-Worker serialisiert die Schreiboperationen und ruft sie außerhalb des Spielthreads auf. Er bündelt Quelländerungen je Basiskachel und führt Elternaufträge nach erfolgreichen Basiskacheln in absteigender Zoomfolge aus. Quellversionen bleiben beim Aufrufer. Terrain verwendet Koordinate, `updatedAtMs` und `contentHash` für die Quittierung. Der externe Satellitenpfad positioniert sich anhand der Revision. Der lokale Worker behält die konkrete Satellitenversion für die Quittierung. Er quittiert erst nach erfolgreicher Verarbeitung oder persistenter Übernahme der restlichen Arbeit. Ein Fehler im Renderkern lässt sich mit derselben Quelle erneut verarbeiten.

Terrain verwendet dieselbe Palette wie der externe Renderer, einschließlich Wasser bis Höhe 90, LOD-Farben und Gras- und Schneeüberblendung. Satelliten und Eltern verwenden die jeweils erste Pixelprobe pro Rasterintervall. Fehlende Kinder ergeben transparente Viertel. Teilupdates auf Zoom 8 erhalten bereits publizierte Nachbarviertel. Die PNG-Datei wird im Zielverzeichnis erzeugt und nach erfolgreichem Kodieren atomar umbenannt. Fehlende Atomizität des Dateisystems wird als Fehler gemeldet. Eine veröffentlichte Kachel wird nie schrittweise überschrieben.

## Übergabe an die Veröffentlichung

Der externe Renderer liefert `metadata.json` mit Schema 6, `serverId`, `displayName`, Kachel- und Chunkgröße, Pixeln pro Block, Zoomgrenzen, `updatedAt`, `generatedChunkBounds`, `generatedTileBounds` und `tileUrl`. Die Bounds sind inklusive X-/Z-Minima und -Maxima. `satelliteTileUrl` kommt hinzu, wenn die Ebene veröffentlicht ist. Manager und OZ Map lesen diese Verträge. OZ Map akzeptiert für die neue native Route zusätzlich das Kachelmuster `/plugins/oz---map-renderer/tile?path={z}/{x}/{y}.png`, für Satelliten mit `satellite/` im Pfadparameter.

Der Manager lädt über seinen Server-Map-Endpunkt. Dessen Backend liest die konfigurierte Renderer-`metadata.json`, ergänzt `worldKey` und `worldName` und validiert aktuell das externe Pfadpräfix `/<serverId>/`. Die native Query-Route braucht dort eine gezielte Freigabe und für eine per HTTPS geladene Manager-Seite einen HTTPS-kompatiblen Kartenendpunkt. Der Manager zeigt Satelliten gemäß der bestehenden Gastfreigabe an.

Der externe Archiv-Endpunkt liefert vorhandene PNGs mit `Cache-Control: public, max-age=60`, Lücken in einer publizierten Ebene transparent mit `no-store` und unbekannte Maps oder Ebenen mit 404. Die native Veröffentlichung, URL-Erkennung, Cache-Header und Datenschutzregeln liegen bei der HTTP-Integration. Der Renderkern gibt Pfade und PNG-Dateien vor. Die Source-Bridge und der HTTP-Export lassen sich weiter am bestehenden Admin-Utils-Vertrag verifizieren.

## Messaufbau

Java 25 und PNGJ 2.1.0 werden nur für den Vergleich zusammen geladen. PNGJ stellt zeilenweise PNG-Kodierung und -Dekodierung in Java bereit. Das Benchmark-Programm verwendet dafür RGBA8-Kacheln und den schnellen adaptiven PNGJ-Filter. [PNGJ-Projekt](https://github.com/leonbloy/pngj) · [Maven-Artefakt](https://central.sonatype.com/artifact/ar.com.hjg/pngj/2.1.0)

```bash
curl -fsSLo /tmp/pngj-2.1.0.jar \
  https://repo.maven.apache.org/maven2/ar/com/hjg/pngj/2.1.0/pngj-2.1.0.jar
JAVA_HOME=/pfad/zum/jdk-25 bash benchmark/run.sh /tmp/pngj-2.1.0.jar ../rw-map-rendering
```

Der zweite Parameter aktiviert den RGBA-Vergleich mit dem externen Renderer. Dafür benötigt dessen Checkout installierte JavaScript-Abhängigkeiten und Node.js 24. Das Skript kompiliert beide Implementierungen in ein temporäres Verzeichnis. Es vergleicht die Dateimenge und alle RGBA-Bytes nach einem Initialrender und einem Teilupdate. Der reine JVM-Benchmark läuft mit dem ersten Parameter.

Die synthetischen, deterministischen Eingaben enthalten Wasser, mehrere Geländetexturen, variierende Satellitenfarben und teilweise transparente Satellitenpixel. Gemessen werden die reine Terrain-Komposition, die Satelliten-Komposition einschließlich Quell-PNG-Dekodierung, vier Elternquadranten, Kodieren und Dekodieren bei Deflate 1, 3 und 6 sowie vier aktualisierte Basiskacheln und 16 deduplizierte Eltern mit Lesen und atomarem Ersetzen vorhandener Dateien. ImageIO- und PNGJ-Decoder lesen für jeden Vergleich dieselben Bytes. Ein separater Kreuzvergleich prüft die Ausgaben beider Encoder mit beiden Decodern.

Jeder Fall erhält drei Aufwärmbatches und fünf Messbatches mit jeweils 8 bis 200 Operationen. Das Skript meldet Median und empirisches P95 der **Batchdurchschnitte** für die Wandzeit, Median der Worker-CPU-Zeit und Java-Allokationen pro Operation, in 2-ms-Intervallen beobachteten JVM-Heap-Peak, JVM-weite GC-Anzahl und GC-Zeit während der fünf Batches sowie die mittlere Größe geschriebener PNGs. Der Heap-Peak enthält den bereits belegten Heap. Die Allokationen erfassen Java-Heap-Bytes des Mess-Threads. Der Dateitest schreibt in das temporäre Dateisystem und enthält die Dateigrößenabfrage für die Messung. Die Werte hängen von CPU, JVM, Dateisystem und Quellbildern ab.

## Messergebnisse

Gemessen mit JDK 25.0.5.1, G1, 256 MiB festem Heap und einem Intel Core i5-10600K unter WSL2. Die Dateimessung lief auf tmpfs. Der Vergleich verwendete den externen Renderer bei `5f89902`. Er bestätigte 20 identische Kachelpfade und RGBA-Bilder für beide Ebenen von Zoom 8 bis 0.

| Arbeitslast | Wandzeit P50 / P95 (ms) | CPU P50 (ms) | Allokation (KiB) | Heap-Peak (MiB) | GC-Anzahl / ms | PNG-Ausgabe (Bytes) |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Terrainbasis, vier Chunks | 0.055 / 0.105 | 0.051 | 257.0 | 150.9 | 2 / 4 | — |
| Satellitenbasis, vier PNGs | 6.895 / 7.089 | 6.814 | 1092.3 | 151.2 | 1 / 3 | — |
| Elternkachel, vier dekodierte Kinder | 0.091 / 0.095 | 0.083 | 256.6 | 152.5 | 3 / 6 | — |
| Teilupdate, 20 Dateien | 62.511 / 70.255 | 62.271 | 13438.4 | 154.0 | 3 / 6 | 282185 |

| Kachel | Codec | Deflate | Encode CPU P50 (ms) | PNG (Bytes) | Decode CPU P50 (ms) | Decode-Allokation (KiB) |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Terrain | ImageIO | 1 | 1.550 | 9925 | 0.523 | 805.4 |
| Terrain | PNGJ | 1 | 0.969 | 9925 | 0.470 | 273.0 |
| Terrain | ImageIO | 3 | 1.658 | 8342 | 0.447 | 805.3 |
| Terrain | PNGJ | 3 | 0.974 | 8342 | 0.396 | 273.0 |
| Terrain | ImageIO | 6 | 2.338 | 4017 | 0.438 | 805.3 |
| Terrain | PNGJ | 6 | 1.857 | 4017 | 0.370 | 273.0 |
| Satellit | ImageIO | 1 | 3.586 | 87825 | 1.131 | 821.8 |
| Satellit | PNGJ | 1 | 2.807 | 83097 | 1.189 | 273.2 |
| Satellit | ImageIO | 3 | 5.596 | 82961 | 1.090 | 821.8 |
| Satellit | PNGJ | 3 | 4.812 | 78514 | 1.028 | 273.2 |
| Satellit | ImageIO | 6 | 14.927 | 75459 | 0.909 | 821.8 |
| Satellit | PNGJ | 6 | 15.894 | 70016 | 0.886 | 273.2 |

## Entscheidung

Der Renderkern verwendet JDK-ImageIO mit Deflate 1 und Java2D-Rastern für die Komposition. Deflate 1 hält vor allem die CPU-Kosten der Satellitenkodierung niedrig. Auf dieser Satellitenkachel kostet Deflate 3 rund 2 ms mehr CPU für rund 4,9 kB weniger Dateigröße. Beim Dekodieren großer Satellitenbilder und von Elternkindern gibt ImageIO nur die tatsächlich verwendeten Rasterpunkte aus. RGBA8 wird direkt in das Zielformat umgepackt.

PNGJ reduziert im Vergleich vor allem die Allokation bei der RGBA8-Dekodierung und kodiert die Testkacheln auf Stufe 1 schneller. Seine Dekodier-CPU-Zeit liegt auf dieser Stufe nahe am optimierten JDK-Pfad. Für den Produktivpfad wären zusätzlich die Farb- und Transparenzkonvertierung für alle Provider-PNGs, die Integration als gemeinsam gepflegte OZ-Tools-Abhängigkeit und ein messbarer Vorteil im Serverbetrieb zu belegen. Die aktuelle Wahl hält den Renderkern bei den JDK-Bibliotheken. Der Benchmark ist eine lokale Messung des Renderkerns. Aussagen zu Spielthread, Pause-Latenz und realem Serverbetrieb erfordern die spätere Laufzeitabnahme.
