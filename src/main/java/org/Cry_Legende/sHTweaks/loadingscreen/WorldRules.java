package org.Cry_Legende.sHTweaks.loadingscreen;

import org.bukkit.World;

/**
 * Without the respawn packet the client keeps the dimension it already has, so the destination must look the same
 * to it: same environment, same height range, same sky and ceiling, same sea level and coordinate scale.
 */
final class WorldRules {

    private WorldRules() {
    }

    static boolean compatible(World from, World to) {
        return from.getEnvironment() == to.getEnvironment()
            && from.getMinHeight() == to.getMinHeight()
            && from.getMaxHeight() == to.getMaxHeight()
            && from.getLogicalHeight() == to.getLogicalHeight()
            && from.hasSkyLight() == to.hasSkyLight()
            && from.hasCeiling() == to.hasCeiling()
            && from.isNatural() == to.isNatural()
            && from.isUltraWarm() == to.isUltraWarm()
            && from.getSeaLevel() == to.getSeaLevel()
            && from.getCoordinateScale() == to.getCoordinateScale();
    }
}
