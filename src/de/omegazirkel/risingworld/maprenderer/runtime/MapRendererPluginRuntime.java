package de.omegazirkel.risingworld.maprenderer.runtime;

import java.util.ArrayList;
import java.util.List;

import de.omegazirkel.risingworld.maprenderer.MapRenderer;
import de.omegazirkel.risingworld.maprenderer.PluginGUI;
import de.omegazirkel.risingworld.maprenderer.PluginSettings;
import de.omegazirkel.risingworld.maprenderer.ui.MapRendererPlayerPluginData;
import de.omegazirkel.risingworld.maprenderer.ui.RendererAdminData;
import de.omegazirkel.risingworld.maprenderer.ui.RendererAdminOverlays;
import de.omegazirkel.risingworld.maprenderer.ui.MapRendererPlayerPluginSettings;
import de.omegazirkel.risingworld.maprenderer.ui.MapRendererPluginInfoStatusProvider;
import de.omegazirkel.risingworld.tools.I18n;
import de.omegazirkel.risingworld.tools.OZLogger;
import de.omegazirkel.risingworld.tools.settings.PlayerPluginAdminSettings;
import de.omegazirkel.risingworld.tools.ui.InventoryOverlayButtons;
import de.omegazirkel.risingworld.tools.ui.PlayerPluginSettingsOverlay;
import de.omegazirkel.risingworld.tools.ui.PluginInfoStatusProviders;
import de.omegazirkel.risingworld.tools.ui.PluginShortcutVisibility;
import de.omegazirkel.risingworld.tools.ui.SharedIndicatorProvider;
import de.omegazirkel.risingworld.tools.ui.SharedIndicators;
import net.risingworld.api.objects.Player;

public final class MapRendererPluginRuntime {
    public static final String COMMAND = "omr";

    private final MapRenderer plugin;
    private final String pluginName;
    private final I18n i18n;
    private final RendererAdminOverlays adminOverlays;
    private final PlayerPluginAdminSettings adminSettings;
    private final PluginGUI gui;
    private final MapRendererPlayerEventHandler events;
    private final List<Runnable> uiRegistrations = new ArrayList<>();

    public MapRendererPluginRuntime(MapRenderer plugin, PluginSettings settings, RendererAdminData data,
            Runnable reloadSettings) {
        this.plugin = plugin;
        pluginName = plugin.getDescription("name");
        i18n = I18n.getInstance(plugin);
        adminSettings = new PlayerPluginAdminSettings(pluginName, plugin.getDescription("version"),
                settings::adminSettingsEntries, reloadSettings::run);
        adminOverlays = new RendererAdminOverlays(plugin, i18n, settings, adminSettings, data);
        gui = new PluginGUI(plugin, adminOverlays);
        events = new MapRendererPlayerEventHandler(plugin, pluginName, settings, i18n, gui);
    }

    public void enable() {
        uiRegistrations.add(() -> PluginShortcutVisibility.unregister(pluginName));
        PluginShortcutVisibility.register(pluginName, player -> MapRendererPlayerPluginSettings.shortcutVisible(pluginName, player));
        uiRegistrations.add(() -> InventoryOverlayButtons.unregisterButtons(pluginName));
        InventoryOverlayButtons.registerButton(pluginName, i18n.get("tc.admin.open"), "oz-map-renderer",
                event -> gui.openMainMenu(event.getPlayer()));
        uiRegistrations.add(() -> SharedIndicators.unregisterProvider(pluginName));
        SharedIndicators.registerProvider(pluginName, new SharedIndicatorProvider() {
            @Override
            public boolean showIndicator(Player player) {
                return false;
            }

            @Override
            public String getIcon(Player player) {
                return "oz-map-renderer";
            }
        });
        String version = plugin.getDescription("version");
        uiRegistrations.add(() -> PluginInfoStatusProviders.unregisterProvider(pluginName));
        PluginInfoStatusProviders.registerProvider(new MapRendererPluginInfoStatusProvider(pluginName, version, COMMAND));
        uiRegistrations.add(PlayerPluginSettingsOverlay.registerScopedPlayerPluginSettings(
                new MapRendererPlayerPluginSettings(pluginName, version)));
        uiRegistrations.add(PlayerPluginSettingsOverlay.registerScopedPlayerPluginData(
                new MapRendererPlayerPluginData(pluginName, version)));
        uiRegistrations.add(PlayerPluginSettingsOverlay.registerScopedPlayerPluginAdminSettings(
                adminSettings));
        OZLogger.getInstance(pluginName).info("✅ " + plugin.getName() + " Plugin is enabled version:" + version);
    }

    public void disable() {
        try {
            adminOverlays.close();
        } catch (RuntimeException | LinkageError ex) {
            System.err.println(pluginName + " admin overlay cleanup failed: " + ex);
        }
        for (Runnable cleanup : uiRegistrations.reversed()) {
            try {
                cleanup.run();
            } catch (RuntimeException | LinkageError ex) {
                System.err.println(pluginName + " UI cleanup failed: " + ex);
            }
        }
        uiRegistrations.clear();
    }

    public void retireUnauthorized() {
        adminOverlays.retireUnauthorized();
    }

    public void disconnect(Player player) {
        adminOverlays.disconnect(player);
    }

    public void open(Player player) {
        gui.openMainMenu(player);
    }

    public MapRendererPlayerEventHandler events() {
        return events;
    }
}
