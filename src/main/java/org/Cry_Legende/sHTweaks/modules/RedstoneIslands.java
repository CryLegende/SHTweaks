package org.Cry_Legende.sHTweaks.modules;

import com.bgsoftware.superiorskyblock.api.SuperiorSkyblockAPI;
import com.bgsoftware.superiorskyblock.api.island.Island;
import org.Cry_Legende.sHTweaks.modules.RedstoneBlocks.ChunkRef;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.function.Predicate;

/**
 * Lien du module redstonelimit avec SuperiorSkyblock2 : qui peut voir les blocs freinés d'une île. Seule classe du module
 * qui référence SuperiorSkyblock2 : chargée seulement quand il est activé.
 */
final class RedstoneIslands {

    /** Vrai si le joueur est membre de l'île qui se trouve à cet endroit. */
    boolean member(Player player, Location at) {
        Island island = SuperiorSkyblockAPI.getIslandAt(at);
        return island != null && island.isMember(SuperiorSkyblockAPI.getPlayer(player));
    }

    /** Les chunks de l'île qui se trouve à cet endroit ; null s'il n'y en a pas. */
    Predicate<ChunkRef> chunks(Location at) {
        Island island = SuperiorSkyblockAPI.getIslandAt(at);
        World world = at.getWorld();
        return island == null || world == null ? null : ref -> island.isInside(world, ref.x(), ref.z());
    }
}
