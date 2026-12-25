package de.omegazirkel.risingworld.maprenderer;

import java.util.ArrayList;
import java.util.List;

import de.omegazirkel.risingworld.maprenderer.ui.RendererAdminOverlays;
import de.omegazirkel.risingworld.tools.I18n;
import de.omegazirkel.risingworld.tools.ui.AssetManager;
import de.omegazirkel.risingworld.tools.ui.MenuItem;
import de.omegazirkel.risingworld.tools.ui.PluginInfoStatusProviders;
import de.omegazirkel.risingworld.tools.ui.PluginMenuManager;
import net.risingworld.api.objects.Player;

public final class PluginGUI {
    private final String pluginName;
    private final I18n i18n;
    private final RendererAdminOverlays adminOverlays;

    public PluginGUI(MapRenderer plugin, RendererAdminOverlays adminOverlays) {
        AssetManager.loadIconFromPlugin(plugin, "oz-map-renderer");
        pluginName = plugin.getDescription("name");
        i18n = I18n.getInstance(plugin);
        this.adminOverlays = adminOverlays;
    }

    public void openMainMenu(Player uiPlayer) {
        List<MenuItem> menuItems = new ArrayList<>();
        menuItems.add(MenuItem.iconKey(pluginName, "info-status", i18n.get("tc.admin.info", uiPlayer), player -> {
            player.hideRadialMenu(true);
            PluginInfoStatusProviders.show(player, pluginName);
        }));
        if (uiPlayer.isAdmin()) {
            menuItems.add(MenuItem.iconKey(pluginName, "oz-map-renderer", i18n.get("tc.admin.title", uiPlayer),
                    player -> {
                        if (!player.isAdmin()) return;
                        player.hideRadialMenu(true);
                        adminOverlays.open(player);
                    }));
        }
        menuItems.add(MenuItem.closeMenu(uiPlayer));
        PluginMenuManager.showMenu(uiPlayer, menuItems);
    }
}
