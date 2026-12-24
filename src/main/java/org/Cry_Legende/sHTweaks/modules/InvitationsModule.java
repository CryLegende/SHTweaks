package org.Cry_Legende.sHTweaks.modules;

import com.bgsoftware.superiorskyblock.api.SuperiorSkyblockAPI;
import com.bgsoftware.superiorskyblock.api.island.Island;
import com.bgsoftware.superiorskyblock.api.island.IslandPrivilege;
import com.bgsoftware.superiorskyblock.api.wrappers.SuperiorPlayer;
import org.Cry_Legende.sHTweaks.Module;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;

import java.util.Collection;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Dit aux menus quelles invitations d'île sont encore valables (modules/invitations.yml) : SuperiorSkyblock2 les oublie au bout
 * de 5 minutes et n'en donne aucune variable. La réponse est lue quand un menu la demande, sans tâche. Et inviter une deuxième
 * fois le même joueur renouvelle son invitation, au lieu de l'annuler.
 */
public final class InvitationsModule extends Module {

    @Override
    protected void load(ConfigurationSection config) {
        renew = config.getBoolean("renouveler", true);
    }

    private static final Pattern INVITE = Pattern.compile("(?i)^/(?:superiorskyblock2:)?(?:is|island|islands) (?:invite|add) (\\S+)\\s*$");
    private boolean renew;

    /** SuperiorSkyblock2 annule l'invitation d'un joueur déjà invité : elle est retirée juste avant, la commande en fait une neuve. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInvite(PlayerCommandPreprocessEvent event) {
        Matcher command = renew ? INVITE.matcher(event.getMessage()) : null;
        if (command == null || !command.matches()) {
            return;
        }
        Player target = plugin.getServer().getPlayerExact(command.group(1));
        SuperiorPlayer sender = SuperiorSkyblockAPI.getPlayer(event.getPlayer());
        Island island = target == null ? null : sender.getIsland();
        // un membre qui n'a pas le droit d'inviter ne retire pas l'invitation d'un autre
        if (island == null || !island.hasPermission(sender, IslandPrivilege.getByName("INVITE_MEMBER"))) {
            return;
        }
        SuperiorPlayer invited = SuperiorSkyblockAPI.getPlayer(target);
        if (island.isInvited(invited)) {
            island.revokeInvite(invited);
        }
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
