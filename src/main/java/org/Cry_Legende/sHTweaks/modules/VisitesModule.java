package org.Cry_Legende.sHTweaks.modules;

import com.bgsoftware.superiorskyblock.api.events.IslandEnterEvent;
import com.bgsoftware.superiorskyblock.api.island.Island;
import com.bgsoftware.superiorskyblock.api.wrappers.SuperiorPlayer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.Cry_Legende.sHTweaks.Module;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Dit aux membres connectés d'une île qu'un joueur vient de s'y téléporter (modules/visites.yml), avec de quoi le faire partir ou
 * fermer l'île d'un clic. Une île qui attend du monde (panneau d'accueil, warp ouvert) n'est pas dérangée. Rien ne tourne : tout
 * se fait à l'arrivée du visiteur.
 */
public final class VisitesModule extends Module {

    private long rest;
    private boolean openIslands;
    /** « île visiteur » → heure de la dernière annonce. */
    private final Map<String, Long> told = new ConcurrentHashMap<>();

    @Override
    protected void load(ConfigurationSection config) {
        rest = Math.max(0, config.getLong("repos-secondes", 600)) * 1000L;
        openIslands = config.getBoolean("iles-ouvertes", false);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEnter(IslandEnterEvent event) {
        if (event.getCause() != IslandEnterEvent.EnterCause.PLAYER_TELEPORT) {
            return;
        }
        SuperiorPlayer visitor = event.getPlayer();
        Island island = event.getIsland();
        Player player = visitor.asPlayer();
        if (player == null || island.isSpawn() || !island.isVisitor(visitor, true) || visitor.hasBypassModeEnabled()
                || !openIslands && expectsVisits(island)) {
            return;
        }
        // un membre du staff invisible n'est annoncé à personne
        List<Player> members = island.getIslandMembers(true).stream().map(SuperiorPlayer::asPlayer).filter(Objects::nonNull)
                .filter(member -> member.isOnline() && member.canSee(player)).toList();
        if (members.isEmpty() || !due(island.getUniqueId() + " " + player.getUniqueId())) {
            return;
        }
        Component line = message("arrivee", "visiteur", player.getName())
                .append(message("partir").clickEvent(ClickEvent.runCommand("/is expel " + player.getName())))
                .append(message("fermer").clickEvent(ClickEvent.runCommand("/is close")));
        members.forEach(member -> member.sendMessage(line));
    }

    /** Panneau d'accueil posé, ou un warp que tout le monde peut prendre : les visites y sont voulues. */
    private static boolean expectsVisits(Island island) {
        return island.getVisitorsLocation(null) != null
                || island.getIslandWarps().values().stream().anyMatch(warp -> !warp.hasPrivateFlag());
    }

    private boolean due(String visit) {
        long now = System.currentTimeMillis();
        if (told.size() > 500) {
            told.values().removeIf(at -> now - at >= rest);
        }
        Long before = told.get(visit);
        if (before != null && now - before < rest) {
            return false;
        }
        told.put(visit, now);
        return true;
    }
}
