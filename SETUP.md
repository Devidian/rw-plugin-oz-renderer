# OZ Map setup / Karteneinrichtung

## Compatibility / Kompatibilität

| Component | Previous release | Setup release |
| --- | --- | --- |
| OZ Tools | 0.43.0 | 0.44.0 |
| OZ Admin Utils | 0.19.0 | 0.20.0 |
| OZ Map Renderer | 0.1.0 | 0.2.0 |
| OZ Map | 0.1.0 | 0.2.0 |
| Manager backend | 0.16.0 | 0.17.0 |

Install Tools first and update the plugins together. The manual native proxy remains supported. Automatic registration requires the compatible backend.

Tools zuerst installieren und die Plugins gemeinsam aktualisieren. Der manuell freigegebene Proxy bleibt verfügbar. Die automatische Anmeldung benötigt das passende Backend.

## Private in-game map

1. Open **/omr → Map renderer administration → Setup** as an administrator. The personal shortcut is optional and initially hidden. Check existing capture radius, admin restriction and cleanup before changing anything.
2. Confirm capture, local provider and rendering separately. Leave HTTP publication off. Public raw data is unnecessary. Disabling it interrupts external consumers. Reload plugins manually after changing provider ownership.
3. Choose **Use local renderer**. This retains your manual URL. Carry a map, visit new chunks with an eligible player, wait for the renderer to resume and use **Test connection**, then **Refresh**. The test samples existing files without requesting new rendering.
4. Open **/ozmap**. Personal exploration, masks, map-item checks and layer permissions still apply. Stopping rendering leaves existing tiles readable.

## Private Ingame-Karte

1. Als Administrator **/omr → Kartenrenderer verwalten → Einrichtung** öffnen. Der persönliche Shortcut ist optional und anfangs aus. Radius, Admin-Beschränkung und Bereinigung prüfen.
2. Erfassung, lokale Datenquelle und Rendering einzeln bestätigen. HTTP-Veröffentlichung ausgeschaltet lassen. Öffentliche Rohdaten sind lokal unnötig. Eine Sperre unterbricht externe Verbraucher. Nach Wechsel der Datenquelle Plugins manuell neu laden.
3. **Lokal verbinden** wählen. Die bisherige URL bleibt gespeichert. Mit berechtigtem Spieler Chunks wechseln und die Wiederaufnahme abwarten. **Verbindung testen** und **Aktualisieren** prüfen vorhandene Dateien ohne Rendering-Auftrag.
4. Mit Karten-Gegenstand **/ozmap** öffnen. Erkundung, Masken und Ebenenrechte gelten weiter. Bei pausiertem Rendering bleiben fertige Kacheln lesbar.

## Manager only / Nur Manager

1. Follow the capture, provider and rendering steps above. OZ Map is optional. Open **Setup → Public Manager map**. If server-level web exposure is disabled, set `Server_WebserverExposePlugins=true` in server.properties and restart manually.
2. Review all plugin routes first. Confirm global web routes and WebSockets separately. These switches affect other plugins and can expose raw exports or permit external connections. Disable unnecessary exports first.
3. Confirm HTTP publication and registration separately. Every generated terrain and satellite tile becomes public without an exploration mask. An existing external source requires another confirmation. Its URL remains stored.
4. Test and refresh. **Confirmed** requires the authenticated Manager to retrieve metadata and a terrain PNG. **Rejected** means check public catalog status, peer IP, query port and Manager HTTPS configuration. **Unsupported** requires a newer backend.
5. Revoke registration to restore the previous source. Disable HTTP separately to stop direct reads. Disabling only HTTP suspends automatic registration until publication resumes.

1. Erfassung, Quelle und Rendering wie oben einrichten. OZ Map ist optional. **Einrichtung → Öffentliche Manager-Karte** öffnen. Bei deaktivierter Serverfreigabe `Server_WebserverExposePlugins=true` in server.properties setzen und den Server manuell neu starten.
2. Alle Plugin-Routen prüfen und unnötige Exporte zuerst deaktivieren. Webrouten und WebSockets einzeln bestätigen. Beide Schalter gelten serverweit und können andere Exporte oder externe Verbindungen freigeben.
3. HTTP und Manager-Anmeldung separat bestätigen. Alle Gelände- und Satellitenkacheln sind ohne Erkundungsmaske öffentlich. Eine externe Quelle wird erst nach zusätzlicher Bestätigung ersetzt. Ihre URL bleibt gespeichert.
4. Testen und aktualisieren. **Bestätigt** setzt voraus, dass der authentifizierte Manager Metadaten und eine Geländekachel abgerufen hat. Bei **Endpunkt abgelehnt** Katalogstatus, Server-IP, Query-Port und HTTPS-Konfiguration prüfen. **Nicht unterstützt** erfordert ein neueres Backend.
5. Die Anmeldung widerrufen, um zur bisherigen Quelle zurückzukehren. HTTP separat abschalten, um direkte Abrufe zu stoppen. Wird nur HTTP ausgeschaltet, pausiert die automatische Anmeldung bis zur erneuten Freigabe.

By default, the admin panel shows `/plugins/oz---map-renderer/` without querying the public IP. Set `displayAddress` to the full map directory URL to display it instead. This setting only affects the display and cannot authorize a Manager endpoint.

Standardmäßig zeigt die Admin-Oberfläche `/plugins/oz---map-renderer/` an, ohne die öffentliche IP abzufragen. Mit `displayAddress` kannst du die vollständige URL des Kartenverzeichnisses anzeigen lassen. Diese Einstellung betrifft nur die Anzeige und erteilt keine Manager-Freigabe.

## Both / Beide

Combine the private setup with approved HTTP publication. Withdraw HTTP to end remote reads while keeping the local map. Die private Einrichtung um die freigegebene HTTP-Veröffentlichung ergänzen. Das Abschalten von HTTP beendet den externen Abruf und lässt die lokale Karte verfügbar.

## Migration and diagnostics / Migration und Diagnose

- Back up sources before switching. Local ownership disables external acknowledgements after reload. Cleanup can remove data needed by the previous renderer. Vor der Migration Quellen sichern. Lokale Verarbeitung deaktiviert nach Reload externe Bestätigungen. Bereinigung kann für die Rückkehr benötigte Daten löschen.
- Select `external` to return to the saved URL. `automatic` prefers that URL and uses local tiles only after local approval. `disabled` closes the map. Mit `external` zur gespeicherten URL zurückkehren. `automatic` bevorzugt die URL und verwendet lokale Kacheln erst nach lokaler Zustimmung. `disabled` schließt die Karte.
- Provider saved but inactive → reload plugins and check Admin Utils storage. Gespeichert, aber inaktiv → Plugins neu laden und Admin-Utils-Datenbank prüfen.
- Missing metadata or no terrain → check eligible movement, pause limits, pending work and the resume delay. Fehlende Metadaten oder Geländekacheln → Bewegung, Pausenlimits, ausstehende Arbeit und Wiederaufnahme prüfen.
- Unreadable tile → check the matching world directory and database together. Unlesbare Kachel → Weltverzeichnis und zugehörige Datenbank gemeinsam prüfen.
