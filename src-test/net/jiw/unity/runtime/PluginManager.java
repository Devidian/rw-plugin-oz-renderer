package net.jiw.unity.runtime;

import net.risingworld.api.Plugin;

/** Test substitute for the native registry used by final Plugin methods. */
public final class PluginManager {
    public static Plugin tools;
    public static Plugin wallet;

    public static Plugin getPluginByName(String name) {
        return switch (name) {
            case "OZ - Tools" -> tools;
            case "OZ - Wallet" -> wallet;
            default -> null;
        };
    }

    public static String getDefinition(int id, String key) {
        return key.equals("name") ? "Example" : "0.1.0";
    }

    public static final java.util.Set<String> paths = new java.util.HashSet<>();
    public static void registerWebserverHandler(int id, String plugin, String path) { paths.add(path); }
    public static void unregisterWebserverHandler(int id, String plugin, String path) { paths.remove(path); }

    public static String getPluginPath(int id) {
        return "target/standalone";
    }
}
