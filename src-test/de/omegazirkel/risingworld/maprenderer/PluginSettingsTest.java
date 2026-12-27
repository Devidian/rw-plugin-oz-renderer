package de.omegazirkel.risingworld.maprenderer;

import static org.junit.Assert.*;

import de.omegazirkel.risingworld.maprenderer.http.Publication;
import de.omegazirkel.risingworld.maprenderer.integration.ManagerPublication;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.Test;

import com.google.gson.JsonParser;

public class PluginSettingsTest {
    private final PluginSettings settings = PluginSettings.getInstance(new MapRenderer());

    @Test
    public void defaultsMatchTheShippedFileAndAdminEntries() throws Exception {
        var json = JsonParser.parseString(Files.readString(Path.of("src/settings.default.json"))).getAsJsonObject();
        var defaults = settings.adminSettingsEntries().stream().collect(Collectors.toMap(
                entry -> entry.getKey(), entry -> entry.getValue()));
        assertEquals(json.keySet(), defaults.keySet());
        defaults.forEach((key, value) -> assertEquals(json.get(key).getAsString(), value));
        assertFalse(settings.renderingEnabled());
        assertEquals(5, settings.maxOnlinePlayers());
        assertEquals(500, settings.tilesPerMinute());
        assertEquals(60, settings.resumeDelaySeconds());
        assertEquals(0, settings.workerCpuMillisPerMinute());
        assertTrue(settings.statisticsEnabled());
        assertEquals(60, settings.statisticsAggregationSeconds());
        assertEquals(7, settings.statisticsRetentionDays());
        assertFalse(settings.publishMap);
        assertEquals("oz-map", settings.serverId);
    }

    @Test
    public void boundaryValuesAreAcceptedAndMalformedEditsPreserveActiveLimits() {
        assertTrue(settings.apply(Map.of("maxOnlinePlayers", "5", "tilesPerMinute", "1200",
                "workerCpuMillisPerMinute", "60000", "statisticsAggregationSeconds", "10",
                "statisticsRetentionDays", "365", "publishMap", "true", "serverId", "some_world")));
        assertFalse(settings.apply(Map.of("maxOnlinePlayers", "-1", "tilesPerMinute", "1201",
                "workerCpuMillisPerMinute", "60001", "statisticsAggregationSeconds", "9",
                "statisticsRetentionDays", "366", "publishMap", "yes", "serverId", "../another-world")));
        assertEquals(5, settings.maxOnlinePlayers());
        assertEquals(1200, settings.tilesPerMinute());
        assertEquals(60_000, settings.workerCpuMillisPerMinute());
        assertEquals(10, settings.statisticsAggregationSeconds());
        assertEquals(365, settings.statisticsRetentionDays());
        assertTrue(settings.publishMap);
        assertEquals("some_world", settings.serverId);
    }

    @Test public void managerApprovalRequiresExplicitOptInAndIsSeparateFromHttp() {
        String binding = "a".repeat(64);
        settings.apply(Map.of("publishMap", "true", "approvedSource", binding));
        assertFalse(settings.managerEnabled());
        assertEquals("", settings.approvedSource());
        settings.apply(Map.of("managerEnabled", "true", "approvedSource", binding));
        assertTrue(settings.managerEnabled());
        assertFalse(settings.publishMap);
        assertEquals(binding, settings.approvedSource());
        assertFalse(settings.approveSource("https://untrusted.example/"));
        settings.apply(Map.of());
        assertFalse(settings.managerEnabled());
        assertEquals("", settings.approvedSource());
    }

    @Test public void displayedEndpointFollowsSettingsWithoutServerLookup() {
        settings.apply(Map.of());
        assertEquals(Publication.ROOT, ManagerPublication.publicAddress(settings, Publication.ROOT));
        String url = "https://maps.example/world";
        for (String configured : java.util.List.of(url, url + "/")) {
            assertTrue(settings.apply(Map.of("displayAddress", configured)));
            assertEquals(url + "/", ManagerPublication.publicAddress(settings, Publication.ROOT));
        }
        settings.apply(Map.of("displayAddress", ""));
        assertEquals(Publication.ROOT, ManagerPublication.publicAddress(settings, Publication.ROOT));
    }

    @Test public void manualAddressCannotEnablePublicationOrIncludeSecrets() {
        assertTrue(settings.apply(Map.of("displayAddress", "https://maps.example/world")));
        assertEquals("https://maps.example/world/", settings.displayAddress());
        for (String invalid : java.util.List.of("file:///tmp", "http://host/?secret=1", "https://user@host/")) {
            assertFalse(settings.apply(Map.of("displayAddress", invalid)));
        }
        assertFalse(settings.publishMap);
    }

    @Test
    public void explicitWorldLimitsSurviveNewDefaults() {
        settings.apply(Map.of("renderingEnabled", "true", "maxOnlinePlayers", "1", "tilesPerMinute", "600"));
        assertTrue(settings.renderingEnabled());
        assertEquals(1, settings.maxOnlinePlayers());
        assertEquals(600, settings.tilesPerMinute());
    }

    @Test
    public void olderFilesReceiveDefaultsForMissingKeys() {
        assertTrue(settings.apply(Map.of("enableWelcomeMessage", "true")));
        assertTrue(settings.enableWelcomeMessage);
        assertFalse(settings.renderingEnabled());
        assertEquals(500, settings.tilesPerMinute());
        assertEquals(7, settings.statisticsRetentionDays());
        assertFalse(settings.publishMap);
    }
}
