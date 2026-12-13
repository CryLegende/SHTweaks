package org.Cry_Legende.sHTweaks.modules;

import org.Cry_Legende.sHTweaks.Module;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.PlayerEggThrowEvent;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Un œuf lancé ne fait pas éclore de poule hors de l'île de son lanceur : ni depuis l'île d'un autre ou hors de toute
 * île, ni sur une île voisine (le point d'impact compte, pas seulement l'endroit où se tient le joueur), ni dans les
 * mondes de la liste (spawn, arène, mini-jeux...).
 */
public final class EggsModule extends Module {

    private volatile Set<String> worlds = Set.of();
    private volatile boolean ownIsland;

    @Override
    protected void load(ConfigurationSection config) {
        Set<String> names = new HashSet<>();
        for (String world : config.getStringList("worlds")) {
            names.add(world.toLowerCase(Locale.ROOT));
        }
        worlds = Set.copyOf(names);
        // Sans SuperiorSkyblock2, il n'y a pas d'île : seule la liste de mondes compte
        ownIsland = config.getBoolean("require-own-island", true)
                && plugin.getServer().getPluginManager().getPlugin("SuperiorSkyblock2") != null;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onEgg(PlayerEggThrowEvent event) {
        Player player = event.getPlayer();
        if (has(player, "bypass")) {
            return;
        }
        Location impact = event.getEgg().getLocation();
        if (worlds.contains(player.getWorld().getName().toLowerCase(Locale.ROOT))
                || worlds.contains(impact.getWorld().getName().toLowerCase(Locale.ROOT))
                || (ownIsland && !Superior.onOwnIsland(player, impact))) {
            event.setHatching(false);
            send(player, "blocked");
        }
    }

    /** Seule classe qui touche à l'API de SuperiorSkyblock2 : chargée seulement si le plugin est là. */
    private static final class Superior {

        /** Le joueur est sur une île dont il est membre, et l'œuf tombe sur la même. */
        static boolean onOwnIsland(Player player, Location impact) {
            com.bgsoftware.superiorskyblock.api.wrappers.SuperiorPlayer member =
                    com.bgsoftware.superiorskyblock.api.SuperiorSkyblockAPI.getPlayer(player);
            com.bgsoftware.superiorskyblock.api.island.Island own = member == null ? null : member.getIsland();
            return own != null
                    && own.equals(com.bgsoftware.superiorskyblock.api.SuperiorSkyblockAPI.getIslandAt(player.getLocation()))
                    && own.equals(com.bgsoftware.superiorskyblock.api.SuperiorSkyblockAPI.getIslandAt(impact));
        }
    }
}
