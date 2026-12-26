package de.omegazirkel.risingworld.maprenderer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import de.omegazirkel.risingworld.tools.settings.AdminSettingsEntry;
import de.omegazirkel.risingworld.tools.settings.AdminSettingsType;
import de.omegazirkel.risingworld.tools.settings.JsonSettingsFile;
import de.omegazirkel.risingworld.tools.settings.SettingsFileEditor;
import net.risingworld.api.World;

public final class PluginSettings {
    private static PluginSettings instance;

    private final MapRenderer plugin;
    private Path settingsFile;
    private volatile Map<String, String> defaultSettings = defaults();
    private volatile Map<String, String> effective = defaultSettings;
    public volatile boolean enableWelcomeMessage;
    public volatile boolean publishMap = false;
    public volatile String serverId = "oz-map";

    public static PluginSettings getInstance(MapRenderer plugin) {
        if (instance == null || instance.plugin != plugin) instance = new PluginSettings(plugin);
        return instance;
    }

    public static PluginSettings getInstance() {
        return instance;
    }

    private PluginSettings(MapRenderer plugin) {
        this.plugin = plugin;
    }

    public String displayAddress() {
        String address = effective.get(Setting.ADDRESS.key);
        return address.isEmpty() || address.endsWith("/") ? address : address + "/";
    }

    private static boolean validAddress(String address) {
        if (address == null || address.length() > 512) return false;
        if (address.isEmpty()) return true;
        try {
            var uri = java.net.URI.create(address);
            return uri.getHost() != null && ("https".equalsIgnoreCase(uri.getScheme())
                    || "http".equalsIgnoreCase(uri.getScheme())) && uri.getUserInfo() == null
                    && uri.getQuery() == null && uri.getFragment() == null && uri.getPort() != 0
                    && uri.getPort() <= 65535 && uri.normalize().equals(uri);
        } catch (IllegalArgumentException invalid) { return false; }
    }

    private volatile boolean managerEnabled;
    private volatile String approvedSource = "";

    public String approvedSource() { return approvedSource; }

    public boolean approveSource(String offer) {
        if (!offer.matches("[0-9a-f]{64}") || !managerEnabled
                || !SettingsFileEditor.writeValue(settingsFile, "approvedSource", offer)) return false;
        initSettings();
        return approvedSource.equals(offer);
    }

    public boolean managerEnabled() { return managerEnabled; }

    public boolean savePublication(boolean manager, boolean enabled) {
        String key = manager ? "managerEnabled" : Setting.PUBLISH.key;
        if (manager && !enabled && !approvedSource.isEmpty()
                && !SettingsFileEditor.writeValue(settingsFile, "approvedSource", "")) return false;
        if (!SettingsFileEditor.writeValue(settingsFile, key, Boolean.toString(enabled))) return false;
        initSettings();
        return (manager ? managerEnabled : publishMap) == enabled;
    }

    public boolean enableRendering() {
        if (!SettingsFileEditor.writeValue(settingsFile, Setting.RENDERING.key, "true")) return false;
        initSettings();
        return renderingEnabled();
    }

    public boolean renderingEnabled() { return Boolean.parseBoolean(effective.get(Setting.RENDERING.key)); }
    public int maxOnlinePlayers() { return integer(Setting.PLAYERS); }
    public int tilesPerMinute() { return integer(Setting.TILES); }
    public int resumeDelaySeconds() { return integer(Setting.DELAY); }
    public int workerCpuMillisPerMinute() { return integer(Setting.CPU); }
    public boolean statisticsEnabled() { return Boolean.parseBoolean(effective.get(Setting.STATISTICS.key)); }
    public int statisticsAggregationSeconds() { return integer(Setting.AGGREGATION); }
    public int statisticsRetentionDays() { return integer(Setting.RETENTION); }

    private int integer(Setting setting) {
        return Integer.parseInt(effective.get(setting.key));
    }

    public Path worldFile() {
        Path pluginPath = Path.of(plugin.getPath() != null ? plugin.getPath() : ".");
        String world;
        try {
            world = World.getName();
        } catch (LinkageError ex) {
            world = "default";
        }
        String name = world == null || world.isBlank() ? "default" : world;
        return pluginPath.resolve("settings." + name.replaceAll("[^A-Za-z0-9._-]", "_") + ".json");
    }

    public boolean initSettings() {
        if (settingsFile == null) settingsFile = worldFile();
        try {
            JsonSettingsFile.prepareWorldSettings(settingsFile);
            var fileValues = JsonSettingsFile.loadFlat(settingsFile);
            defaultSettings = validatedDefaults(JsonSettingsFile.loadFlat(settingsFile.resolveSibling("settings.default.json")));
            return apply(fileValues);
        } catch (IOException | RuntimeException ex) {
            System.err.println(plugin.getName() + " cannot load " + settingsFile + ": " + ex.getMessage());
            return false;
        }
    }

    /** Retains the template's informational mode without linking the Tools editor. */
    public void loadStandalone() {
        Path file = worldFile();
        try {
            Path defaults = file.resolveSibling("settings.default.json");
            if (Files.notExists(file) && Files.exists(defaults)) Files.copy(defaults, file);
            defaultSettings = validatedDefaults(readStandalone(defaults));
            apply(readStandalone(file));
        } catch (IOException | RuntimeException ex) {
            System.err.println(plugin.getName() + " cannot load " + file + ": " + ex.getMessage());
        }
    }

    private static Map<String, String> readStandalone(Path file) throws IOException {
        if (Files.notExists(file)) return Map.of();
        var json = com.google.gson.JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        Map<String, String> values = new LinkedHashMap<>();
        json.entrySet().forEach(entry -> {
            if (entry.getValue().isJsonPrimitive()) values.put(entry.getKey(), entry.getValue().getAsString());
        });
        return values;
    }

    boolean apply(Map<String, String> values) {
        Map<String, String> next = new LinkedHashMap<>();
        Map<String, String> previous = effective;
        for (Setting setting : Setting.values()) {
            String value = values.getOrDefault(setting.key, defaultSettings.get(setting.key));
            if (!setting.valid.test(value)) {
                System.err.println(plugin.getName() + " invalid setting " + setting.key + "; keeping previous value");
                value = previous.get(setting.key);
            }
            next.put(setting.key, value);
        }
        managerEnabled = "true".equals(values.get("managerEnabled"));
        String permission = values.getOrDefault("approvedSource", "");
        approvedSource = managerEnabled && permission.matches("[0-9a-f]{64}") ? permission : "";
        publishMap = Boolean.parseBoolean(next.get(Setting.PUBLISH.key));
        serverId = next.get(Setting.SERVER.key);
        enableWelcomeMessage = Boolean.parseBoolean(next.get(Setting.WELCOME.key));
        effective = Map.copyOf(next);
        return !previous.equals(next);
    }

    public List<AdminSettingsEntry> adminSettingsEntries() {
        List<AdminSettingsEntry> entries = new ArrayList<>();
        for (Setting setting : Setting.values()) {
            entries.add(new AdminSettingsEntry(setting.key, setting.key, "",
                    effective.get(setting.key), defaultSettings.get(setting.key), setting.type(), false,
                    value -> setting.valid.test(value) && SettingsFileEditor.writeValue(settingsFile, setting.key, value)));
        }
        return entries;
    }

    private static Map<String, String> defaults() {
        return validatedDefaults(Map.of());
    }

    private static Map<String, String> validatedDefaults(Map<String, String> values) {
        Map<String, String> defaults = new LinkedHashMap<>();
        for (Setting setting : Setting.values()) {
            String value = values.get(setting.key);
            defaults.put(setting.key, value != null && setting.valid.test(value) ? value : setting.initial);
        }
        return Map.copyOf(defaults);
    }

    private enum Setting {
        RENDERING("renderingEnabled", "false", PluginSettings::isBoolean),
        PLAYERS("maxOnlinePlayers", "5", integerRange(0, Integer.MAX_VALUE)),
        TILES("tilesPerMinute", "500", integerRange(1, 1200)),
        DELAY("resumeDelaySeconds", "60", integerRange(0, Integer.MAX_VALUE)),
        CPU("workerCpuMillisPerMinute", "0", integerRange(0, 60_000)),
        STATISTICS("statisticsEnabled", "true", PluginSettings::isBoolean),
        AGGREGATION("statisticsAggregationSeconds", "60", integerRange(10, Integer.MAX_VALUE)),
        RETENTION("statisticsRetentionDays", "7", integerRange(1, 365)),
        ADDRESS("displayAddress", "", PluginSettings::validAddress),
        PUBLISH("publishMap", "false", PluginSettings::isBoolean),
        SERVER("serverId", "oz-map", value -> value != null && value.matches("[a-zA-Z0-9_-]{1,64}")),
        WELCOME("enableWelcomeMessage", "false", PluginSettings::isBoolean);

        final String key;
        final String initial;
        final Predicate<String> valid;

        Setting(String key, String initial, Predicate<String> valid) {
            this.key = key;
            this.initial = initial;
            this.valid = valid;
        }

        AdminSettingsType type() {
            if (this == SERVER || this == ADDRESS) return AdminSettingsType.STRING;
            return isBoolean(initial) ? AdminSettingsType.BOOLEAN : AdminSettingsType.INTEGER;
        }
    }

    private static boolean isBoolean(String value) {
        return "true".equals(value) || "false".equals(value);
    }

    private static Predicate<String> integerRange(int minimum, int maximum) {
        return value -> {
            try {
                int parsed = Integer.parseInt(value);
                return parsed >= minimum && parsed <= maximum;
            } catch (NumberFormatException ex) {
                return false;
            }
        };
    }
}
