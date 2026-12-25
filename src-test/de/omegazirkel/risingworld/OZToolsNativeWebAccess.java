package de.omegazirkel.risingworld;

/** Supplies the game-owned route switch to the JVM-only HTTP tests. */
public final class OZToolsNativeWebAccess {
    private static volatile boolean enabled;

    private OZToolsNativeWebAccess() {}

    public static boolean routesEnabled() { return enabled; }
    public static void setRoutesEnabled(boolean value) { enabled = value; }
}
