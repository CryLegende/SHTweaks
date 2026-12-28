package org.Cry_Legende.sHTweaks.loadingscreen;

import org.bukkit.World;

/**
 * Without the respawn packet the client keeps the dimension it already has, so the destination must look the same
 * to it: same environment, same height range, same sky and ceiling, same coordinate scale.
 *
 * <p>The sea level and the flat worlds are left out: {@link SharedSky} makes them the same for every client.</p>
 *
 * <p>{@code isNatural} and {@code isUltraWarm} are left out on purpose: since 26.1 the server answers them from the time
 * of day of each world, so two identical worlds differ whenever it is night in one of them.</p>
 */
final class WorldRules {

    private WorldRules() {
    }

    /** What keeps the loading screen between these worlds, or null when nothing does. */
    static String difference(World from, World to) {
        if (from.getEnvironment() != to.getEnvironment()) return "environnement";
        if (from.getMinHeight() != to.getMinHeight() || from.getMaxHeight() != to.getMaxHeight()
            || from.getLogicalHeight() != to.getLogicalHeight()) return "hauteurs";
        if (from.hasSkyLight() != to.hasSkyLight() || from.hasCeiling() != to.hasCeiling()) return "ciel";
        if (from.getCoordinateScale() != to.getCoordinateScale()) return "echelle";
        return null;
    }
}
