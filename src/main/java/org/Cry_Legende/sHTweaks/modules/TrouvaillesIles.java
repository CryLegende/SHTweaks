package org.Cry_Legende.sHTweaks.modules;

import com.bgsoftware.superiorskyblock.api.SuperiorSkyblockAPI;
import com.bgsoftware.superiorskyblock.api.events.IslandGenerateBlockEvent;
import com.bgsoftware.superiorskyblock.api.world.Dimension;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Le générateur à lave et eau de SuperiorSkyblock2 : un minerai est noté quand l'île le sort, avec sa chance dans la table de
 * l'île, et trouvé quand un joueur le casse. Un minerai posé à la main n'est jamais noté, il ne dit donc rien.
 */
final class TrouvaillesIles implements Listener {

    /** Minerais notés et jamais cassés par un joueur (piston, explosion) : au-delà, on repart de zéro. */
    private static final int MAX_BORN = 20_000;

    private record Born(Material type, double chance) {
    }

    private record Spot(UUID world, long block) {
    }

    private final TrouvaillesModule module;
    private final Map<Spot, Born> born = new ConcurrentHashMap<>();

    TrouvaillesIles(TrouvaillesModule module) {
        this.module = module;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGenerate(IslandGenerateBlockEvent event) {
        // la pierre d'abord : neuf blocs sur dix, et rien à faire pour elle
        Material type = Material.matchMaterial(event.getBlock().getGlobalKey());
        if (type == null || !module.listed(type)) {
            return;
        }
        Location at = event.getLocation();
        Dimension dimension = SuperiorSkyblockAPI.getProviders().getWorldsProvider().getIslandsWorldDimension(at.getWorld());
        int total = dimension == null ? 0 : event.getIsland().getGeneratorTotalAmount(dimension);
        if (total <= 0) {
            return;
        }
        double chance = 100.0 * event.getIsland().getGeneratorAmount(event.getBlock(), dimension) / total;
        if (!module.answers(chance)) {
            return;
        }
        if (born.size() >= MAX_BORN) {
            born.clear();
        }
        born.put(new Spot(at.getWorld().getUID(), at.toBlockKey()), new Born(type, chance));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        if (born.isEmpty()) {
            return;
        }
        Block block = event.getBlock();
        Born ore = born.remove(new Spot(block.getWorld().getUID(), block.getBlockKey()));
        if (ore != null && ore.type() == block.getType()) {
            module.mined(event.getPlayer(), block, ore.chance());
        }
    }
}
