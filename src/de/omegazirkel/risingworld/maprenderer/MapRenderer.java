package de.omegazirkel.risingworld.maprenderer;

import net.risingworld.api.events.general.HttpRequestEvent;
import de.omegazirkel.risingworld.maprenderer.runtime.MapRendererRuntime;

import net.risingworld.api.Plugin;
import net.risingworld.api.events.EventMethod;
import net.risingworld.api.events.Listener;
import net.risingworld.api.events.Threading;
import net.risingworld.api.events.player.PlayerCommandEvent;
import net.risingworld.api.events.player.PlayerConnectEvent;
import net.risingworld.api.events.player.PlayerDisconnectEvent;
import net.risingworld.api.events.player.PlayerSpawnEvent;

/**
 * Rising World entry point. This is intentionally the plugin's only event
 * listener; all runtime and feature logic is delegated to the runtime.
 */
public class MapRenderer extends Plugin implements Listener {
    private volatile MapRendererRuntime runtime;

    @Override
    public void onEnable() {
        runtime = new MapRendererRuntime(this);
        try {
            runtime.enable();
            registerEventListener(this);
        } catch (RuntimeException | LinkageError failure) {
            onDisable();
            throw failure;
        }
    }

    @Override
    public void onDisable() {
        if (runtime != null) {
            runtime.disable();
            runtime = null;
        }
    }

    @EventMethod(Threading.Async)
    public void onHttpRequest(HttpRequestEvent event) {
        var current = runtime;
        if (current != null) current.onHttpRequest(event);
    }

    @EventMethod(Threading.Sync)
    public void onPlayerCommand(PlayerCommandEvent event) {
        runtime.onPlayerCommand(event);
    }

    @EventMethod(Threading.Sync)
    public void onPlayerConnect(PlayerConnectEvent event) {
        runtime.onPlayerConnect(event);
    }

    @EventMethod(Threading.Sync)
    public void onPlayerDisconnect(PlayerDisconnectEvent event) {
        runtime.onPlayerDisconnect(event);
    }

    @EventMethod(Threading.Sync)
    public void onPlayerSpawnEvent(PlayerSpawnEvent event) {
        runtime.onPlayerSpawn(event);
    }
}
