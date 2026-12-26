package de.omegazirkel.risingworld.maprenderer.runtime;

import net.risingworld.api.events.general.HttpRequestEvent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.HashSet;
import java.util.Set;

import de.omegazirkel.risingworld.maprenderer.MapRenderer;
import de.omegazirkel.risingworld.maprenderer.PluginSettings;
import de.omegazirkel.risingworld.maprenderer.RendererService;
import de.omegazirkel.risingworld.maprenderer.integration.OzIntegration;
import net.risingworld.api.Server;
import net.risingworld.api.Timer;
import net.risingworld.api.events.player.PlayerCommandEvent;
import net.risingworld.api.events.player.PlayerConnectEvent;
import net.risingworld.api.events.player.PlayerDisconnectEvent;
import net.risingworld.api.events.player.PlayerSpawnEvent;
import net.risingworld.api.objects.Player;

/** Owns the world settings watcher, renderer lifecycle and optional informational fallback. */
public final class MapRendererRuntime {
    private final MapRenderer plugin;
    private final PluginSettings settings;
    private final OzIntegration oz;
    private final Set<Integer> connected = new HashSet<>();
    private final Timer watcher = new Timer(2, 2, -1, this::maintain);
    private MapRendererPluginRuntime ui;
    private Runnable refreshSetup = () -> {};
    private Runnable removeSetup = () -> {};
    private volatile RendererService renderer;
    private StandaloneCommands standalone;
    private volatile boolean running;
    private Path file;
    private FileTime modified;

    public MapRendererRuntime(MapRenderer plugin) {
        this.plugin = plugin;
        settings = PluginSettings.getInstance(plugin);
        oz = new OzIntegration(plugin);
    }

    public void enable() {
        running = true;
        file = settings.worldFile();
        if (oz.supportsMapSetup()) {
            settings.initSettings();
            renderer = new RendererService(plugin, settings);
            var manager = new de.omegazirkel.risingworld.maprenderer.integration.ManagerPublication(settings, renderer);
            removeSetup = manager::close;
            refreshSetup = manager::maintain;
            refreshSetup.run();
            syncPlayers();
            ui = new MapRendererPluginRuntime(plugin, settings, renderer, this::reloadSettings);
            ui.enable();
            oz.registerShortcut("oz-map-renderer", plugin.getName(), ui::open);
        } else {
            settings.loadStandalone();
            standalone = new StandaloneCommands(plugin, settings);
            System.err.println(plugin.getName() + " requires OZ Tools for rendering and administration");
        }
        modified = modificationTime();
        watcher.start();
    }

    private FileTime modificationTime() {
        try {
            return Files.getLastModifiedTime(file);
        } catch (IOException missing) {
            return null;
        }
    }

    private void maintain() {
        if (!running) return;
        if (renderer != null && !plugin.isMainThread()) {
            plugin.enqueue(this::maintain);
            return;
        }
        FileTime current = modificationTime();
        if (current != null && !current.equals(modified)) reloadSettings();
        if (renderer != null) syncPlayers();
        refreshSetup.run();
        if (ui != null) ui.retireUnauthorized();
    }

    private void reloadSettings() {
        if (!running) return;
        modified = modificationTime();
        if (renderer == null) settings.loadStandalone();
        else settings.initSettings();
    }

    private void syncPlayers() {
        connected.clear();
        for (Player player : Server.getAllPlayers()) connected.add(player.getID());
        renderer.players(connected.size());
    }

    public void onHttpRequest(HttpRequestEvent event) {
        var current = renderer;
        if (current != null) current.onHttpRequest(event);
    }

    public void onPlayerConnect(PlayerConnectEvent event) {
        if (renderer != null && !event.isCancelled()) {
            connected.add(event.getPlayer().getID());
            renderer.players(connected.size());
        }
    }

    public void onPlayerDisconnect(PlayerDisconnectEvent event) {
        if (renderer != null) {
            connected.remove(event.getPlayer().getID());
            renderer.players(connected.size());
        }
        if (ui != null) ui.disconnect(event.getPlayer());
    }

    public void disable() {
        running = false;
        if (watcher.isActive()) watcher.kill();
        try {
            try { removeSetup.run(); } finally { if (ui != null) ui.disable(); }
        } finally {
            try {
                oz.close();
            } finally {
                connected.clear();
                if (renderer != null) renderer.close();
            }
        }
    }

    public void onPlayerCommand(PlayerCommandEvent event) {
        if (ui != null) ui.events().onPlayerCommand(event);
        else if (standalone != null) standalone.command(event);
    }

    public void onPlayerSpawn(PlayerSpawnEvent event) {
        if (ui != null) ui.events().onPlayerSpawn(event);
        else if (standalone != null) standalone.spawn(event);
    }
}
