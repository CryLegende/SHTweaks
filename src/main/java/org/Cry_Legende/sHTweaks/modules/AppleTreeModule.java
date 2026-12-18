package org.Cry_Legende.sHTweaks.modules;

import fr.topicfly.SHAppleTree.ActionLog;
import fr.topicfly.SHAppleTree.DropItem;
import fr.topicfly.SHAppleTree.LeafRoll;
import fr.topicfly.SHAppleTree.Settings;
import org.Cry_Legende.sHTweaks.Module;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.LeavesDecayEvent;
import org.bukkit.inventory.ItemStack;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Drops en plus (pomme, pomme dorée, fèves de cacao...) quand des feuilles naturelles disparaissent ou sont cassées.
 * <p>
 * Code de Topicfly (SHAppleTree, dépôt TopicflyOffi), repris dans SHTweaks avec son paquet fr.topicfly.SHAppleTree ;
 * ses auteurs sont Topicfly et Cry_Legende.
 */
public final class AppleTreeModule extends Module {

    private static final List<String> ORIGINS = List.of("decay", "break");
    private static final List<String> SUBCOMMANDS = List.of("saveitem", "list", "remove");
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_-]{1,32}");

    private volatile Settings settings;
    // Fichier du module tel que lu : saveitem et remove le modifient puis le relisent
    private volatile ConfigurationSection config;
    private LeafRoll roll;
    private String logsFolder;

    @Override
    protected void load(ConfigurationSection file) {
        config = file;
        settings = Settings.load(file, plugin.getLogger(), "modules/" + id() + ".yml");
        logsFolder = file.getString("logs-folder", "SHAppleTree");
        roll = new LeafRoll(() -> settings, plugin.getLogger());
        plugin.getLogger().info("appletree : drops chargés, " + settings.decay().items().size()
                + " à la disparition des feuilles, " + settings.breaking().items().size() + " à la casse.");
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onLeavesDecay(LeavesDecayEvent event) {
        roll.onLeavesDecay(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        roll.onBlockBreak(event);
    }

    // ------------------------------------------------------------------ commandes d'administration

    @Override
    protected boolean hasCommand() {
        return true;
    }

    @Override
    protected void command(CommandSender sender, String[] args) {
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "saveitem" -> saveItem(sender, args);
            case "list" -> list(sender);
            case "remove" -> remove(sender, args);
            default -> send(sender, "admin-usage", "commands", String.join("|", SUBCOMMANDS));
        }
    }

    /** /shtweaks appletree saveitem &lt;decay|break&gt; &lt;nom&gt; [chance] : l'item tenu en main devient un drop. */
    private void saveItem(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            send(sender, "players-only");
            return;
        }
        if (args.length < 3 || !ORIGINS.contains(args[1].toLowerCase(Locale.ROOT))) {
            send(player, "saveitem-usage");
            return;
        }
        String origin = args[1].toLowerCase(Locale.ROOT);
        String name = args[2];
        if (!NAME.matcher(name).matches()) {
            send(player, "invalid-name");
            return;
        }
        double chance = 1.0;
        if (args.length >= 4) {
            try {
                chance = Double.parseDouble(args[3]);
            } catch (NumberFormatException e) {
                chance = Double.NaN;
            }
            if (Double.isNaN(chance) || chance < 0 || chance > 100) {
                send(player, "invalid-chance");
                return;
            }
        }
        ItemStack hand = player.getInventory().getItemInMainHand();
        if (hand.getType() == Material.AIR) {
            send(player, "no-item-in-hand");
            return;
        }
        try {
            // L'entrée porte la chance et l'item complet, comme l'écrivait le plugin d'origine
            YamlConfiguration entry = new YamlConfiguration();
            entry.set("chance", chance);
            entry.set("itemstack", hand.clone());
            plugin.writeModuleEntry(id(), "drops." + origin + ".items", name, entry.saveToString().lines().toList());
        } catch (IOException | InvalidConfigurationException e) {
            plugin.getLogger().warning("appletree : " + "modules/" + id() + ".yml non écrit : " + e.getMessage());
            send(player, "write-error");
            return;
        }
        plugin.reloadModule(plugin.getServer().getConsoleSender(), id());
        send(player, "save-success", "name", name, "type", origin);
        ActionLog.write(plugin, logsFolder, "drops", player.getName() + " -> saveitem (" + origin + " " + name + ", "
                + hand.getType().name().toLowerCase(Locale.ROOT) + " x" + hand.getAmount() + ", " + chance + " %)");
    }

    /** /shtweaks appletree list : les drops en place, par origine. */
    private void list(CommandSender sender) {
        Settings current = settings;
        send(sender, "list-header");
        listOrigin(sender, "decay", current.decay());
        listOrigin(sender, "break", current.breaking());
    }

    private void listOrigin(CommandSender sender, String origin, Settings.DropTable table) {
        send(sender, table.enabled() ? "list-origin-on" : "list-origin-off", "type", origin);
        if (table.items().isEmpty()) {
            send(sender, "list-empty");
            return;
        }
        for (DropItem drop : table.items()) {
            ItemStack stack = drop.itemStack();
            String item = stack.getType().name().toLowerCase(Locale.ROOT) + (stack.getAmount() > 1 ? " x" + stack.getAmount() : "");
            send(sender, stack.hasItemMeta() ? "list-item-custom" : "list-item",
                    "name", drop.name(), "item", item, "chance", trim(drop.chance()));
        }
    }

    private static String trim(double value) {
        return value == Math.rint(value) ? String.valueOf((long) value) : String.valueOf(value);
    }

    /** /shtweaks appletree remove &lt;decay|break&gt; &lt;nom&gt; : retire un drop du fichier du module. */
    private void remove(CommandSender sender, String[] args) {
        if (args.length < 3 || !ORIGINS.contains(args[1].toLowerCase(Locale.ROOT))) {
            send(sender, "remove-usage");
            return;
        }
        String origin = args[1].toLowerCase(Locale.ROOT);
        String name = args[2];
        // Dans le fichier, pas seulement dans les valeurs du jar
        if (!config.contains("drops." + origin + ".items." + name, true)) {
            send(sender, "remove-unknown", "name", name, "type", origin);
            return;
        }
        try {
            plugin.removeModuleEntry(id(), "drops." + origin + ".items", name);
        } catch (IOException | InvalidConfigurationException e) {
            plugin.getLogger().warning("appletree : " + "modules/" + id() + ".yml non écrit : " + e.getMessage());
            send(sender, "write-error");
            return;
        }
        plugin.reloadModule(plugin.getServer().getConsoleSender(), id());
        send(sender, "remove-success", "name", name, "type", origin);
        ActionLog.write(plugin, logsFolder, "drops", sender.getName() + " -> remove (" + origin + " " + name + ")");
    }

    @Override
    protected List<String> complete(CommandSender sender, String[] args) {
        if (args.length == 1) {
            return filter(SUBCOMMANDS, args[0]);
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        boolean saveitem = sub.equals("saveitem");
        boolean remove = sub.equals("remove");
        if (saveitem || remove) {
            if (args.length == 2) {
                return filter(ORIGINS, args[1]);
            }
            if (args.length == 3) {
                if (remove) {
                    Settings.DropTable table = args[1].equalsIgnoreCase("break") ? settings.breaking() : settings.decay();
                    return filter(table.items().stream().map(DropItem::name).toList(), args[2]);
                }
                return suggestion("tab-name");
            }
            if (saveitem && args.length == 4) {
                return suggestion("tab-chance");
            }
        }
        return List.of();
    }

    private List<String> suggestion(String key) {
        String text = text(key);
        return text.isEmpty() ? List.of() : List.of(text);
    }

    private static List<String> filter(List<String> options, String typed) {
        String prefix = typed.toLowerCase(Locale.ROOT);
        List<String> result = new ArrayList<>();
        for (String option : options) {
            if (option.toLowerCase(Locale.ROOT).startsWith(prefix)) {
                result.add(option);
            }
        }
        return result;
    }
}
