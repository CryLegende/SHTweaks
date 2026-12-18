package org.Cry_Legende.sHTweaks.modules;

import org.Cry_Legende.sHTweaks.Module;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Petites fonctions de base qui ne méritent ni un plugin ni un module à elles seules, chacune avec très peu d'options
 * et sa section dans modules/essentials.yml. Aujourd'hui : les zones ({@link EssentialsZones}).
 */
public final class EssentialsModule extends Module {

    // Remplacée d'un bloc au rechargement pendant que les évènements la lisent
    private volatile EssentialsZones zones;

    @Override
    protected void load(ConfigurationSection config) {
        if (!config.getBoolean("zones.enabled")) {
            return;
        }
        EssentialsZones.RegionLookup lookup = null;
        if (plugin.getServer().getPluginManager().isPluginEnabled("WorldGuard")) {
            lookup = EssentialsWorldGuard.lookup();
        } else {
            plugin.getLogger().warning(path("zones") + " : WorldGuard absent, seules les zones __global__ (un monde entier) s'appliquent.");
        }
        Map<String, Map<String, EssentialsZones.Zone>> areas = EssentialsZones.parse(
                config.getConfigurationSection("zones.areas"), plugin.getLogger(), "modules/" + id() + ".yml");
        EssentialsZones loaded = new EssentialsZones(plugin, areas, config.getBoolean("zones.effect-icon", true),
                config.getBoolean("zones.effect-particles", false), lookup);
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

    @Override
    protected boolean hasCommand() {
        return true;
    }

    /** /shtweaks essentials stats : ce que font les zones et ce qu'elles coûtent. */
    @Override
    protected void command(CommandSender sender, String[] args) {
        if (args.length != 1 || !args[0].equalsIgnoreCase("stats")) {
            send(sender, "usage");
            return;
        }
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

    @Override
    protected List<String> complete(CommandSender sender, String[] args) {
        return args.length == 1 ? List.of("stats") : List.of();
    }
}
