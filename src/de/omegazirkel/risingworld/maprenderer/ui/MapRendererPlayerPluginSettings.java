package de.omegazirkel.risingworld.maprenderer.ui;

import de.omegazirkel.risingworld.tools.ui.BasePlayerPluginSettingsPanel;
import de.omegazirkel.risingworld.tools.ui.PlayerPluginSettings;
import de.omegazirkel.risingworld.tools.I18n;
import de.omegazirkel.risingworld.OZTools;
import de.omegazirkel.risingworld.tools.ui.InventoryOverlayPanel;
import de.omegazirkel.risingworld.tools.ui.PluginShortcutVisibility;
import net.risingworld.api.objects.Player;


public class MapRendererPlayerPluginSettings extends PlayerPluginSettings {

    public MapRendererPlayerPluginSettings(String pluginLabel, String pluginVersion) {
        this.pluginLabel = pluginLabel;
        this.pluginVersion = pluginVersion;
    }

    public static boolean shortcutVisible(String pluginName, Player player) {
        return player != null && shortcutVisible(pluginName, player.getDbID(), OZTools.playerSettings());
    }

    static boolean shortcutVisible(String pluginName, int playerId,
            de.omegazirkel.risingworld.tools.PlayerSettings settings) {
        return playerId > 0 && settings != null && settings.getBoolean(
                playerId, PluginShortcutVisibility.playerSettingKey(pluginName)).orElse(false);
    }

    @Override
    public BasePlayerPluginSettingsPanel createPlayerPluginSettingsUIElement(Player uiPlayer) {
        return new BasePlayerPluginSettingsPanel(uiPlayer, pluginLabel) {

            @Override
            protected void redrawContent() {
                flexWrapper.removeAllChilds();
                var shortcut = defaultSettingsContainer();
                shortcut.addChild(defaultSettingsLabel(I18n.getInstance(pluginLabel).get("tc.shortcut.visible", uiPlayer)));
                shortcut.addChild(switchButtons(uiPlayer, shortcutVisible(pluginLabel, uiPlayer), event -> {
                    var preferences = OZTools.playerSettings();
                    if (!uiPlayer.equals(event.getPlayer()) || preferences == null || uiPlayer.getDbID() <= 0) return;
                    preferences.setBoolean(uiPlayer.getDbID(), PluginShortcutVisibility.playerSettingKey(pluginLabel),
                            !shortcutVisible(pluginLabel, uiPlayer));
                    InventoryOverlayPanel.refreshAllVisible();
                    redrawContent();
                }));
                flexWrapper.addChild(shortcut);
            }

        };
    }

}
