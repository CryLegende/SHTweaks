package org.Cry_Legende.sHTweaks.modules;

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.protection.ApplicableRegionSet;
import com.sk89q.worldguard.protection.managers.RegionManager;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import org.bukkit.entity.Player;

import java.util.List;

/** Seule classe du module raccourcis qui touche à WorldGuard : sans lui elle n'est jamais chargée. */
final class RaccourcisRegions {

    private RaccourcisRegions() {
    }

    /** Le joueur est-il dans la région « name » de son monde ? Région ou monde inconnus : non. */
    static boolean inRegion(Player player, String name) {
        RegionManager manager = WorldGuard.getInstance().getPlatform().getRegionContainer().get(BukkitAdapter.adapt(player.getWorld()));
        if (manager == null) {
            return false;
        }
        ProtectedRegion region = manager.getRegion(name);
        return region != null && region.contains(player.getLocation().getBlockX(), player.getLocation().getBlockY(),
                player.getLocation().getBlockZ());
    }

    /** Le joueur est-il dans l'une de ces régions (sans tenir compte des majuscules) ? */
    static boolean inAnyRegion(Player player, List<String> names) {
        ApplicableRegionSet applicable = WorldGuard.getInstance().getPlatform().getRegionContainer().createQuery()
                .getApplicableRegions(BukkitAdapter.adapt(player.getLocation()));
        for (String name : names) {
            if (applicable.getRegions().stream().anyMatch(region -> region.getId().equalsIgnoreCase(name))) {
                return true;
            }
        }
        return false;
    }
}
