package org.Cry_Legende.sHTweaks.modules;

import com.bgsoftware.superiorskyblock.api.SuperiorSkyblockAPI;
import com.bgsoftware.superiorskyblock.api.island.Island;
import com.bgsoftware.superiorskyblock.api.island.IslandPrivilege;
import com.bgsoftware.superiorskyblock.api.wrappers.SuperiorPlayer;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldguard.LocalPlayer;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.bukkit.WorldGuardPlugin;
import com.sk89q.worldguard.protection.regions.RegionQuery;
import org.Cry_Legende.sHTweaks.Module;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityPlaceEvent;

import java.util.Locale;
import java.util.Set;
import java.util.logging.Level;
import java.util.stream.Collectors;

/**
 * Pose d'entités là où le joueur ne peut pas construire. WorldGuard 7.0.20 ne lit pas {@link EntityPlaceEvent} : il ne
 * protège que les objets qu'il connaît (support d'armure, bateau, wagonnet...), et SuperiorSkyblock2 non plus, si bien
 * que les coussins de la 26.3 se posaient au spawn et sur l'île des autres. Ici, toute entité posée par un joueur suit
 * le drapeau build de WorldGuard à l'endroit visé (contournements de WorldGuard compris) et, sur une île, le droit
 * « construire » de SuperiorSkyblock2 (mode bypass compris).
 */
public final class EntityPlaceModule extends Module {

    private Set<String> ignored;
    private boolean islands;

    @Override
    protected void load(ConfigurationSection config) {
        ignored = config.getStringList("ignored-entities").stream()
                .map(name -> name.trim().toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
        islands = config.getBoolean("islands", true) && Bukkit.getPluginManager().isPluginEnabled("SuperiorSkyblock2");
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityPlace(EntityPlaceEvent event) {
        Player player = event.getPlayer();
        if (player == null || ignored.contains(event.getEntityType().getKey().getKey())) {
            return;
        }
        Location target = event.getEntity().getLocation();
        if (!deniedByRegions(player, target) && !(islands && Skyblock.denied(player, target))) {
            return;
        }
        event.setCancelled(true);
        send(player, "denied");
    }

    private boolean deniedByRegions(Player player, Location target) {
        try {
            LocalPlayer local = WorldGuardPlugin.inst().wrapPlayer(player);
            if (WorldGuard.getInstance().getPlatform().getSessionManager().hasBypass(local, BukkitAdapter.adapt(target.getWorld()))) {
                return false;
            }
            RegionQuery query = WorldGuard.getInstance().getPlatform().getRegionContainer().createQuery();
            return !query.testBuild(BukkitAdapter.adapt(target), local);
        } catch (RuntimeException | LinkageError e) {
            plugin.getLogger().log(Level.WARNING, "Lecture des régions WorldGuard impossible (entityplace)", e);
            return false;
        }
    }

    /** Classe à part : chargée seulement quand SuperiorSkyblock2 est présent. */
    private static final class Skyblock {

        private static final IslandPrivilege BUILD = IslandPrivilege.getByName("BUILD");

        static boolean denied(Player player, Location target) {
            Island island = SuperiorSkyblockAPI.getIslandAt(target);
            if (island == null) {
                return false;
            }
            SuperiorPlayer who = SuperiorSkyblockAPI.getPlayer(player);
            return !who.hasBypassModeEnabled() && !island.hasPermission(who, BUILD);
        }
    }
}
