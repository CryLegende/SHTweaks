package org.Cry_Legende.sHTweaks.loadingscreen;

import org.bukkit.World;

/**
 * Without the respawn packet the client keeps the dimension it already has, so the destination must look the same
 * to it: same environment, same height range, same sky and ceiling, same coordinate scale.
 *
 * <p>The sea level goes one way only. A client that holds a flat world (sea at -63) draws the sky all the way down in a
 * normal world (sea at 63) too, which is right for our void worlds. A client that holds a normal world would draw a
 * black void below y 63 in a flat one: it must take the respawn packet, once, and keeps the flat world afterwards.</p>
 *
 * <p>{@code isNatural} and {@code isUltraWarm} are left out on purpose: since 26.1 the server answers them from the time
 * of day of each world, so two identical worlds differ whenever it is night in one of them.</p>
 */
final class WorldRules {

    private WorldRules() {
    }

    /** What keeps the loading screen between these worlds, or null when nothing does. */
    static String difference(World from, World to, int heldSeaLevel) {
        if (from.getEnvironment() != to.getEnvironment()) return "environnement";
        if (from.getMinHeight() != to.getMinHeight() || from.getMaxHeight() != to.getMaxHeight()
            || from.getLogicalHeight() != to.getLogicalHeight()) return "hauteurs";
        if (from.hasSkyLight() != to.hasSkyLight() || from.hasCeiling() != to.hasCeiling()) return "ciel";
        if (from.getCoordinateScale() != to.getCoordinateScale()) return "echelle";
        if (heldSeaLevel > to.getSeaLevel()) return "niveau de la mer " + heldSeaLevel + " -> " + to.getSeaLevel();
        return null;
    }
}
