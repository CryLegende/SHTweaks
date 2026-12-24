package org.Cry_Legende.sHTweaks.modules;

import com.bgsoftware.superiorskyblock.api.SuperiorSkyblockAPI;
import com.bgsoftware.superiorskyblock.api.island.Island;
import com.bgsoftware.superiorskyblock.api.wrappers.SuperiorPlayer;
import org.Cry_Legende.sHTweaks.Module;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

import java.util.Collection;
import java.util.Locale;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Dit aux menus quelles invitations d'île sont encore valables (modules/invitations.yml) : SuperiorSkyblock2 les oublie au bout
 * de 5 minutes et n'en donne aucune variable. Ni tâche ni écouteur : la réponse est lue quand un menu la demande.
 */
public final class InvitationsModule extends Module {

    @Override
    protected void load(ConfigurationSection config) {
        // rien à régler
    }

    @Override
    protected String placeholder(Player player, String key) {
        SuperiorPlayer self = SuperiorSkyblockAPI.getPlayer(player);
        if (key.equals("envoyees")) {
            Island island = self.getIsland();
            return island == null ? "" : list(island.getInvitedPlayers());
        }
        if (key.equals("attente")) {
            Island island = self.getIsland();
            return island == null ? "" : island.getInvitedPlayers().stream().map(SuperiorPlayer::getName).collect(Collectors.joining(", "));
        }
        if (key.equals("recues")) {
            return String.valueOf(self.getInvites().size());
        }
        if (key.equals("par")) {
            return list(self.getInvites().stream().flatMap(island -> island.getIslandMembers(true).stream()).toList());
        }
        return null;
    }

    /**
     * « ;Tom;tom;Lea;lea; » : encadrés, pour qu'un menu cherche « ;Tom; » sans trouver « Tomas », et aussi en minuscules, pour
     * un pseudo tapé sans majuscules (DeluxeMenus compare lettre à lettre).
     */
    static String list(Collection<SuperiorPlayer> players) {
        return players.isEmpty() ? "" : players.stream().map(SuperiorPlayer::getName)
                .flatMap(name -> Stream.of(name, name.toLowerCase(Locale.ROOT)).distinct()).collect(Collectors.joining(";", ";", ";"));
    }
}
