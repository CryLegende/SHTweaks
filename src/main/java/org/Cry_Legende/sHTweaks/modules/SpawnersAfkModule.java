package org.Cry_Legende.sHTweaks.modules;

import com.earth2me.essentials.IEssentials;
import net.ess3.api.events.AfkStatusChangeEvent;
import org.Cry_Legende.sHTweaks.Module;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Un joueur AFK (Essentials) ne fait plus apparaître de monstres : ses spawners s'arrêtent, comme les apparitions
 * naturelles autour de lui.
 * <p>
 * Le module ne regarde aucun spawner : il retire seulement le joueur AFK de ceux qui comptent pour les apparitions
 * ({@link Player#setAffectsSpawning}), au moment où il passe AFK, et le remet quand il revient. Un spawner (vanilla, ou
 * WildStacker avec le correctif « affectsSpawning ») s'active alors exactement comme avant : un joueur qui compte à
 * moins de la portée réelle de ce spawner. La portée n'est plus une valeur à tenir d'accord avec les améliorations
 * d'île : elle suit celle du spawner, 16, 20, 24 ou 32 blocs, sans scan ni calcul à chaque apparition.
 * <p>
 * Remplace NoSpawnerForAfk (cube de {@code check-range} blocs autour du spawner, une recherche de joueurs à chaque
 * apparition, et sans effet sur les apparitions que WildStacker fond dans une pile voisine).
 * <p>
 * Les changements d'état AFK arrivent de plusieurs fils (régions) : la liste des joueurs coupés est concurrente et
 * l'indicateur du joueur est un simple booléen que le serveur relit à chaque tick de spawner.
 */
public final class SpawnersAfkModule extends Module {

    /** Joueurs dont ce module a retiré l'indicateur « compte pour les apparitions ». */
    private final Set<UUID> muted = ConcurrentHashMap.newKeySet();
    private volatile Set<String> worlds = Set.of();
    private IEssentials essentials;

    @Override
    protected void load(ConfigurationSection config) {
        worlds = Set.copyOf(config.getStringList("worlds"));
        essentials = (IEssentials) plugin.getServer().getPluginManager().getPlugin("Essentials");
        // Démarrage ou rechargement : les joueurs déjà AFK
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            apply(player, isAfk(player));
        }
    }

    @Override
    protected void unload() {
        for (UUID id : muted) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                player.setAffectsSpawning(true);
            }
        }
        muted.clear();
    }

    private boolean isAfk(Player player) {
        return essentials != null && essentials.getUser(player).isAfk();
    }

    /** Le joueur compte-t-il pour les apparitions ? Non s'il est AFK, dans un monde réglé, sans la permission bypass. */
    private void apply(Player player, boolean afk) {
        boolean mute = afk && (worlds.isEmpty() || worlds.contains(player.getWorld().getName())) && !has(player, "bypass");
        UUID id = player.getUniqueId();
        if (mute) {
            muted.add(id);
            if (player.getAffectsSpawning()) {
                player.setAffectsSpawning(false);
            }
        } else if (muted.remove(id)) {
            player.setAffectsSpawning(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onAfk(AfkStatusChangeEvent event) {
        Player player = event.getAffected().getBase();
        if (player != null && player.isOnline()) {
            apply(player, event.getValue());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        muted.remove(event.getPlayer().getUniqueId());
    }

    /** Le joueur est un nouvel objet après sa mort : son indicateur est remis à zéro par le serveur. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        if (muted.contains(player.getUniqueId())) {
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (player.isOnline()) {
                    apply(player, isAfk(player));
                }
            });
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        Player player = event.getPlayer();
        if (!worlds.isEmpty() || muted.contains(player.getUniqueId())) {
            apply(player, isAfk(player));
        }
    }

    @Override
    protected boolean hasCommand() {
        return true;
    }

    @Override
    protected void command(CommandSender sender, String[] args) {
        if (args.length > 1 || (args.length == 1 && !args[0].equalsIgnoreCase("status"))) {
            send(sender, "usage");
            return;
        }
        List<String> names = new ArrayList<>();
        for (UUID id : muted) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                names.add(player.getName());
            }
        }
        names.sort(String.CASE_INSENSITIVE_ORDER);
        String list = names.isEmpty() ? "-" : String.join(", ", names.size() > 20 ? names.subList(0, 20) : names);
        send(sender, "status", "count", String.valueOf(names.size()), "players", list);
    }

    @Override
    protected List<String> complete(CommandSender sender, String[] args) {
        return args.length == 1 ? List.of("status") : List.of();
    }
}
