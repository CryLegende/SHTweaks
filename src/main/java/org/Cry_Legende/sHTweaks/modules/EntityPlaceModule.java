package org.Cry_Legende.sHTweaks.modules;

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldguard.LocalPlayer;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.bukkit.WorldGuardPlugin;
import com.sk89q.worldguard.protection.regions.RegionQuery;
import org.Cry_Legende.sHTweaks.Module;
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
 * Pose d'entités dans les régions WorldGuard où l'on ne peut pas construire. WorldGuard 7.0.20 ne lit pas
 * {@link EntityPlaceEvent} : il ne protège que les objets qu'il connaît (support d'armure, bateau, wagonnet...), si bien
 * que les coussins de la 26.3 se posaient au spawn. Ici, toute entité posée par un joueur suit le drapeau build de
 * WorldGuard à l'endroit visé, avec ses contournements (bypass, membres et propriétaires des régions).
 */
public final class EntityPlaceModule extends Module {

    private Set<String> ignored;

    @Override
    protected void load(ConfigurationSection config) {
        ignored = config.getStringList("ignored-entities").stream()
                .map(name -> name.trim().toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityPlace(EntityPlaceEvent event) {
        Player player = event.getPlayer();
        if (player == null || ignored.contains(event.getEntityType().getKey().getKey())) {
            return;
        }
        Location target = event.getEntity().getLocation();
        try {
            LocalPlayer local = WorldGuardPlugin.inst().wrapPlayer(player);
            if (WorldGuard.getInstance().getPlatform().getSessionManager().hasBypass(local, BukkitAdapter.adapt(target.getWorld()))) {
                return;
            }
            RegionQuery query = WorldGuard.getInstance().getPlatform().getRegionContainer().createQuery();
            if (query.testBuild(BukkitAdapter.adapt(target), local)) {
                return;
            }
        } catch (RuntimeException | LinkageError e) {
            plugin.getLogger().log(Level.WARNING, "Lecture des régions WorldGuard impossible (entityplace)", e);
            return;
        }
        event.setCancelled(true);
        send(player, "denied");
    }
}
