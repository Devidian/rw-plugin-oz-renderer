package de.omegazirkel.risingworld.maprenderer.ui;

import java.util.HashMap;
import java.util.Map;

import de.omegazirkel.risingworld.maprenderer.MapRenderer;
import de.omegazirkel.risingworld.maprenderer.PluginSettings;
import de.omegazirkel.risingworld.tools.I18n;
import de.omegazirkel.risingworld.tools.settings.PlayerPluginAdminSettings;
import net.risingworld.api.objects.Player;
import net.risingworld.api.ui.UITarget;

/** Owns at most one administration overlay per connected administrator. */
public final class RendererAdminOverlays implements AutoCloseable {
    private final MapRenderer plugin;
    private final I18n i18n;
    private final PluginSettings settings;
    private final PlayerPluginAdminSettings adminSettings;
    private final RendererAdminData data;
    private final Map<Player, RendererAdminOverlay> panels = new HashMap<>();
    private boolean closed;

    public RendererAdminOverlays(MapRenderer plugin, I18n i18n, PluginSettings settings,
            PlayerPluginAdminSettings adminSettings, RendererAdminData data) {
        this.plugin = plugin;
        this.i18n = i18n;
        this.settings = settings;
        this.adminSettings = adminSettings;
        this.data = data;
    }

    public void open(Player player) {
        if (closed || !player.isAdmin()) return;
        disconnect(player);
        var panel = new RendererAdminOverlay(player, plugin::enqueue, i18n, settings, adminSettings, data,
                panels::remove);
        panels.put(player, panel);
        player.addUIElement(panel, UITarget.Modal);
    }

    public void disconnect(Player player) {
        var panel = panels.remove(player);
        if (panel != null) panel.detach();
    }

    public void retireUnauthorized() {
        panels.entrySet().removeIf(entry -> {
            if (entry.getKey().isAdmin()) return false;
            entry.getValue().detach();
            return true;
        });
    }

    @Override
    public void close() {
        closed = true;
        panels.values().forEach(RendererAdminOverlay::detach);
        panels.clear();
    }
}
