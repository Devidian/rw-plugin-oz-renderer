package de.omegazirkel.risingworld.maprenderer.ui;

import static org.junit.Assert.*;
import de.omegazirkel.risingworld.tools.PlayerSettings;
import de.omegazirkel.risingworld.tools.ui.PluginShortcutVisibility;
import java.sql.DriverManager;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ShortcutTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @Test public void hiddenUntilSelectedAndErasedWithPlayer() throws Exception {
        String name = "OZ - Map Renderer";
        String db = "jdbc:sqlite:" + temp.newFile();
        try (var connection = DriverManager.getConnection(db)) {
            var prefs = new PlayerSettings(connection);
            assertFalse(MapRendererPlayerPluginSettings.shortcutVisible(name, 1, prefs));
            prefs.setBoolean(1, PluginShortcutVisibility.playerSettingKey(name), true);
            assertFalse(MapRendererPlayerPluginSettings.shortcutVisible(name, 2, prefs));
        }
        try (var connection = DriverManager.getConnection(db)) {
            var prefs = new PlayerSettings(connection);
            assertTrue(MapRendererPlayerPluginSettings.shortcutVisible(name, 1, prefs));
            prefs.erasePlayer(1);
            assertFalse(MapRendererPlayerPluginSettings.shortcutVisible(name, 1, prefs));
        }
    }
}
