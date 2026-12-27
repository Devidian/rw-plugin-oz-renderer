package de.omegazirkel.risingworld.maprenderer.integration;

import de.omegazirkel.risingworld.OZTools;
import de.omegazirkel.risingworld.OZToolsNativeWebAccess;
import de.omegazirkel.risingworld.maprenderer.PluginSettings;
import de.omegazirkel.risingworld.maprenderer.RendererService;
import de.omegazirkel.risingworld.maprenderer.http.Publication;
import de.omegazirkel.risingworld.tools.bridge.MapSetupBridge;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import net.risingworld.api.objects.Player;

/** Server-thread lifecycle. No HTTP target, credentials or player data cross the connector. */
public final class ManagerPublication implements AutoCloseable {
    private static final String FEATURE = "nativeMap";
    private final PluginSettings settings;
    private final RendererService renderer;
    private final Runnable remove;
    private AutoCloseable feature;
    private boolean waiting;
    private volatile boolean closed;
    private long retryAt;

    public ManagerPublication(PluginSettings settings, RendererService renderer) {
        this.settings = settings;
        this.renderer = renderer;
        remove = MapSetupBridge.register("renderer", this::state, this::apply);
    }

    public static String publicAddress(PluginSettings settings, String path) {
        String configured = settings.displayAddress();
        return configured.isEmpty() ? path : configured;
    }

    private Map<String,String> state() {
        var result = new HashMap<>(renderer.diagnostics());
        result.put("manager", Boolean.toString(settings.managerEnabled()));
        if (enabled()) result.put("managerUrl", publicAddress(settings, Publication.ROOT));
        return result;
    }

    private boolean enabled() {
        return !closed && settings.managerEnabled() && settings.publishMap && OZToolsNativeWebAccess.routesEnabled();
    }

    private boolean apply(Player player, MapSetupBridge.Action action) {
        if (closed || !player.isAdmin()) return false;
        boolean saved = switch (action) {
            case RENDER -> settings.enableRendering();
            case TEST -> { check(); yield true; }
            case HTTP, HIDE -> settings.savePublication(false, action == MapSetupBridge.Action.HTTP);
            case MANAGER, REVOKE -> settings.savePublication(true, action == MapSetupBridge.Action.MANAGER);
            case REPLACE -> enabled() && settings.approveSource(MapSetupBridge.state("tools").getOrDefault("offer", ""))
                    && send();
            default -> false;
        };
        maintain();
        return saved;
    }

    private void check() {
        if (closed) return;
        renderer.testPublication();
        waiting = true;
        retryAt = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
    }

    private boolean send() {
        if (!enabled() || !OZTools.isGameConnectorFeatureReady(FEATURE)) return false;
        String sample = renderer.diagnostics().getOrDefault("sample", "");
        return MapSetupBridge.publishSample(sample, settings.approvedSource());
    }

    public void maintain() {
        if (!enabled()) {
            withdraw();
            return;
        }
        if (feature == null) {
            feature = OZTools.registerGameConnectorFeature(FEATURE, this::check);
            check();
        }
        if (waiting && "done".equals(renderer.diagnostics().get("test"))) {
            waiting = false;
            send();
        }
        if (System.nanoTime() - retryAt >= 0 && OZTools.isGameConnectorFeatureReady(FEATURE)
                && !"external".equals(MapSetupBridge.state("tools").get("status"))) check();
    }

    private void withdraw() {
        waiting = false;
        if (feature == null) return;
        try { feature.close(); }
        catch (Exception failure) { throw new IllegalStateException("Cannot withdraw Manager map", failure); }
        feature = null;
    }

    @Override public void close() {
        closed = true;
        remove.run();
        withdraw();
    }
}
