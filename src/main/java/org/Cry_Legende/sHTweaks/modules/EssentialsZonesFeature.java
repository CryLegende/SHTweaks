package org.Cry_Legende.sHTweaks.modules;

import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

import java.util.Locale;
import java.util.Map;

/**
 * Fonction « zones » : vitesse de marche, effets, commande à l'entrée, objets et expérience gardés à la mort, par
 * région WorldGuard. Le travail est dans {@link EssentialsZones}, branché sur les sessions WorldGuard par
 * {@link EssentialsWorldGuard} ; ici, les évènements du joueur (connexion, monde, mort) et le décompte de
 * {@code /shtweaks essentials stats}.
 */
final class EssentialsZonesFeature extends EssentialsFeature {

    // Remplacée d'un bloc au rechargement pendant que les évènements la lisent
    private volatile EssentialsZones zones;

    @Override
    protected String messageSection() {
        // Les textes de la fonction étaient déjà sous « essentials » quand elle était seule
        return "essentials";
    }

    @Override
    protected void load(ConfigurationSection config) {
        EssentialsZones.RegionLookup lookup = null;
        if (plugin.getServer().getPluginManager().isPluginEnabled("WorldGuard")) {
            lookup = EssentialsWorldGuard.lookup();
        } else {
            plugin.getLogger().warning(path("enabled") + " : WorldGuard absent, seules les zones __global__ (un monde entier) s'appliquent.");
        }
        Map<String, Map<String, EssentialsZones.Zone>> areas = EssentialsZones.parse(
                config.getConfigurationSection("areas"), plugin.getLogger(), "modules/essentials.yml");
        EssentialsZones loaded = new EssentialsZones(plugin, areas, config.getBoolean("effect-icon", true),
                config.getBoolean("effect-particles", false), lookup);
        zones = loaded;
        loaded.start();
    }

    @Override
    protected void unload() {
        EssentialsZones old = zones;
        zones = null;
        if (old != null) {
            old.stop();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        EssentialsZones z = zones;
        if (z != null) {
            z.refresh(event.getPlayer(), false, true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        EssentialsZones z = zones;
        if (z != null) {
            z.release(event.getPlayer());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        EssentialsZones z = zones;
        if (z != null) {
            z.refresh(event.getPlayer(), false, false);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDeath(PlayerDeathEvent event) {
        EssentialsZones z = zones;
        if (z != null) {
            z.death(event);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDied(PlayerDeathEvent event) {
        EssentialsZones z = zones;
        if (z != null) {
            z.died(event.getEntity());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent event) {
        EssentialsZones z = zones;
        if (z != null) {
            z.refreshLater(event.getPlayer(), false);
        }
    }

    /** /shtweaks essentials stats : ce que font les zones et ce qu'elles coûtent. */
    void stats(CommandSender sender) {
        EssentialsZones z = zones;
        if (z == null) {
            send(sender, "zones-off");
            return;
        }
        long crossings = z.crossings.sum();
        long updates = z.updates.sum();
        send(sender, "stats",
                "zones", String.valueOf(z.zoneCount()),
                "players", String.valueOf(z.playersAffected()),
                "crossings", String.valueOf(crossings),
                "concerned", String.valueOf(z.concerned.sum()),
                "entries", String.valueOf(z.entries.sum()),
                "avgcross", String.format(Locale.ROOT, "%.2f", crossings == 0 ? 0 : z.crossNanos.sum() / 1000.0 / crossings),
                "avgupdate", String.format(Locale.ROOT, "%.2f", updates == 0 ? 0 : z.updateNanos.sum() / 1000.0 / updates));
    }
}
