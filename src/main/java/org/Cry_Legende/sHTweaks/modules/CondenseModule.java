package org.Cry_Legende.sHTweaks.modules;

import org.Cry_Legende.sHTweaks.Module;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.stream.IntStream;

/**
 * « /condense allpages » : la commande /condense (Essentials) compacte aussi chacune des autres pages d'inventaire de
 * SHInventoryPages, avec les règles de /condense sans argument ({@link Condenser}). Le module se place devant
 * l'exécuteur de la commande et lui laisse tout le reste ; passer par l'exécuteur couvre ses alias. Les pages passent
 * d'abord (SHInventoryPages garde juste avant une copie de toutes les pages, inventaire porté compris), puis
 * l'inventaire porté. Chaque page est compactée chez elle et un seul message résume le tout.
 */
public final class CondenseModule extends Module implements CommandExecutor, TabCompleter {

    /** Une page posée comme inventaire porté : ses 36 emplacements. */
    private static final int[] PAGE_SLOTS = IntStream.range(0, 36).toArray();
    /** Inventaire porté : rangement, barre d'action et main secondaire, jamais l'armure (comme /condense). */
    private static final int[] WORN_SLOTS = IntStream.concat(IntStream.range(0, 36), IntStream.of(40)).toArray();

    private String commandName;
    private String argument;
    private String permission;
    private int cooldownTicks;
    private final Condenser condenser = new Condenser();
    private final Map<UUID, Integer> lastUse = new ConcurrentHashMap<>();
    private PluginCommand command;
    private CommandExecutor original;
    private TabCompleter originalCompleter;
    private BukkitTask retry;
    private BukkitTask recipes;

    @Override
    protected void load(ConfigurationSection config) {
        String name = config.getString("command", "condense").trim();
        commandName = (name.startsWith("/") ? name.substring(1) : name).toLowerCase(Locale.ROOT);
        argument = config.getString("argument", "allpages").trim();
        permission = config.getString("permission", "shcommands.condense").trim();
        cooldownTicks = Math.max(0, config.getInt("cooldown-ticks", 40));
        if (argument.isEmpty()) {
            plugin.getLogger().warning(path("argument") + " vide : module condense sans effet.");
            return;
        }
        // Recettes lues d'avance, quelques secondes après le démarrage : le premier compactage ne les attend pas
        recipes = plugin.getServer().getScheduler().runTaskLater(plugin, condenser::prepare, 100L);
        if (!install()) {
            // Plugin de la commande pas encore prêt : nouvel essai une fois tous les plugins démarrés
            retry = plugin.getServer().getScheduler().runTask(plugin, () -> {
                retry = null;
                if (!install()) {
                    warn("command", "commande /" + commandName + " introuvable, module condense sans effet.");
                }
            });
        }
    }

    @Override
    protected void unload() {
        if (retry != null) {
            retry.cancel();
            retry = null;
        }
        if (recipes != null) {
            recipes.cancel();
            recipes = null;
        }
        if (command != null && command.getExecutor() == this) {
            command.setExecutor(original);
            command.setTabCompleter(originalCompleter);
        }
        command = null;
        lastUse.clear();
    }

    /** Se place devant l'exécuteur de la commande. Vrai si c'est fait. */
    private boolean install() {
        PluginCommand found = plugin.getServer().getPluginCommand(commandName);
        if (found == null) {
            return false;
        }
        CommandExecutor current = found.getExecutor();
        if (current == this) {
            return true;
        }
        command = found;
        original = current;
        originalCompleter = found.getTabCompleter();
        found.setExecutor(this);
        found.setTabCompleter(this);
        return true;
    }

    private boolean allowed(Player player) {
        return (permission.isEmpty() || player.hasPermission(permission)) && has(player, "allpages");
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command cmd, @NotNull String label, @NotNull String[] args) {
        if (args.length > 0 && args[0].equalsIgnoreCase(argument) && sender instanceof Player player && allowed(player)) {
            // Une commande peut être lancée depuis le fil d'un monde : les pages se changent sur le fil du serveur, entre deux ticks
            plugin.getServer().getScheduler().runTask(plugin, () -> condenseAllPages(player));
            return true;
        }
        return original.onCommand(sender, cmd, label, args);
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command cmd, @NotNull String alias, @NotNull String[] args) {
        List<String> base = null;
        if (originalCompleter != null) {
            base = originalCompleter.onTabComplete(sender, cmd, alias, args);
        } else if (original instanceof TabCompleter completer) {
            base = completer.onTabComplete(sender, cmd, alias, args);
        }
        if (args.length != 1 || !(sender instanceof Player player) || !allowed(player)
                || !argument.toLowerCase(Locale.ROOT).startsWith(args[0].toLowerCase(Locale.ROOT))) {
            return base;
        }
        List<String> options = new ArrayList<>();
        options.add(argument);
        if (base != null) {
            base.stream().filter(option -> !option.equalsIgnoreCase(argument)).forEach(options::add);
        }
        return options;
    }

    /** Thread principal. */
    private void condenseAllPages(Player player) {
        if (!player.isOnline()) {
            return;
        }
        int now = Bukkit.getCurrentTick();
        Integer last = lastUse.get(player.getUniqueId());
        if (last != null && now - last < cooldownTicks) {
            send(player, "cooldown");
            return;
        }
        switch (CondensePages.state(player)) {
            case LOADING -> {
                send(player, "loading");
                return;
            }
            case CLOSED -> {
                send(player, "unavailable");
                return;
            }
            case READY -> {
            }
        }
        lastUse.put(player.getUniqueId(), now);
        PlayerInventory inventory = player.getInventory();
        // Objets pris, blocs obtenus, pages où quelque chose a été compacté
        int[] totals = new int[3];
        try {
            CondensePages.apply(player, "condense_allpages", page -> add(totals, condenser.condense(inventory, PAGE_SLOTS)));
            add(totals, condenser.condense(inventory, WORN_SLOTS));
        } catch (RuntimeException e) {
            plugin.getLogger().log(Level.SEVERE, "/" + commandName + " " + argument + " de " + player.getName() + " interrompu", e);
            send(player, "error");
            return;
        }
        if (totals[0] == 0) {
            send(player, "nothing");
            return;
        }
        send(player, "done", "items", String.valueOf(totals[0]), "blocks", String.valueOf(totals[1]),
                "pages", String.valueOf(totals[2]));
    }

    private static void add(int[] totals, Condenser.Outcome outcome) {
        if (outcome.consumed() > 0) {
            totals[0] += outcome.consumed();
            totals[1] += outcome.produced();
            totals[2]++;
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        lastUse.remove(event.getPlayer().getUniqueId());
    }
}
