package org.Cry_Legende.sHTweaks;

import org.Cry_Legende.sHTweaks.modules.AmbientSoundsModule;
import org.Cry_Legende.sHTweaks.modules.AmethystModule;
import org.Cry_Legende.sHTweaks.modules.AnvilCostModule;
import org.Cry_Legende.sHTweaks.modules.AnvilsModule;
import org.Cry_Legende.sHTweaks.modules.BonemealModule;
import org.Cry_Legende.sHTweaks.modules.ChestShopModule;
import org.Cry_Legende.sHTweaks.modules.CollecteursModule;
import org.Cry_Legende.sHTweaks.modules.CondenseModule;
import org.Cry_Legende.sHTweaks.modules.CropsModule;
import org.Cry_Legende.sHTweaks.modules.DoorsModule;
import org.Cry_Legende.sHTweaks.modules.EggsModule;
import org.Cry_Legende.sHTweaks.modules.ElevageModule;
import org.Cry_Legende.sHTweaks.modules.MobMoneyModule;
import org.Cry_Legende.sHTweaks.modules.EntityPlaceModule;
import org.Cry_Legende.sHTweaks.modules.FarmlandModule;
import org.Cry_Legende.sHTweaks.modules.InvisibleFramesModule;
import org.Cry_Legende.sHTweaks.modules.IslandRankModule;
import org.Cry_Legende.sHTweaks.modules.ItemsModule;
import org.Cry_Legende.sHTweaks.modules.KittycannonModule;
import org.Cry_Legende.sHTweaks.modules.LavaWarnModule;
import org.Cry_Legende.sHTweaks.modules.PetsModule;
import org.Cry_Legende.sHTweaks.modules.PlayerInteractModule;
import org.Cry_Legende.sHTweaks.modules.RamassageModule;
import org.Cry_Legende.sHTweaks.modules.RecountModule;
import org.Cry_Legende.sHTweaks.modules.RedstoneLimitModule;
import org.Cry_Legende.sHTweaks.modules.RedstoneModule;
import org.Cry_Legende.sHTweaks.modules.RefillModule;
import org.Cry_Legende.sHTweaks.modules.SculkModule;
import org.Cry_Legende.sHTweaks.modules.SellWandConfirmModule;
import org.Cry_Legende.sHTweaks.modules.SignEditModule;
import org.Cry_Legende.sHTweaks.modules.SlimesModule;
import org.Cry_Legende.sHTweaks.modules.SpawnersAfkModule;
import org.Cry_Legende.sHTweaks.modules.SpamKickModule;
import org.Cry_Legende.sHTweaks.modules.VoidModule;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

public class SHTweaks extends JavaPlugin implements TabCompleter {

    /**
     * Module connu du plugin. Son nom sert de clé dans config.yml et messages.yml, et de segment
     * dans ses permissions (shtweaks.&lt;module&gt;.&lt;permission&gt;).
     *
     * @param factory         appelé seulement si les plugins requis sont là (ses classes ne sont pas chargées sinon)
     * @param requiredPlugins plugins sans lesquels le module reste coupé
     */
    private record Entry(String id, Supplier<Module> factory, String... requiredPlugins) {

        /** Premier plugin requis absent ou désactivé, ou null s'ils sont tous là. */
        String missingPlugin(PluginManager plugins) {
            for (String required : requiredPlugins) {
                if (!plugins.isPluginEnabled(required)) {
                    return required;
                }
            }
            return null;
        }
    }

    private static final List<Entry> ENTRIES = List.of(
            new Entry("items", ItemsModule::new),
            new Entry("anvils", AnvilsModule::new),
            new Entry("crops", CropsModule::new),
            new Entry("sculk", SculkModule::new),
            new Entry("amethyst", AmethystModule::new),
            new Entry("farmland", FarmlandModule::new),
            new Entry("bonemeal", BonemealModule::new),
            new Entry("slimes", SlimesModule::new),
            new Entry("signedit", SignEditModule::new, "SuperiorSkyblock2"),
            new Entry("doors", DoorsModule::new),
            new Entry("redstone", RedstoneModule::new, "SuperiorSkyblock2"),
            new Entry("redstonelimit", RedstoneLimitModule::new),
            new Entry("recount", RecountModule::new, "SuperiorSkyblock2"),
            new Entry("islandrank", IslandRankModule::new, "SuperiorSkyblock2"),
            new Entry("collecteurs", CollecteursModule::new, "AdvancedChests"),
            new Entry("ramassage", RamassageModule::new, "AdvancedChests"),
            new Entry("chestshop", ChestShopModule::new, "ChestShop", "AdvancedChests"),
            new Entry("sellwandconfirm", SellWandConfirmModule::new, "WildTools"),
            new Entry("lavawarn", LavaWarnModule::new),
            new Entry("ambientsounds", AmbientSoundsModule::new),
            new Entry("refill", RefillModule::new),
            new Entry("condense", CondenseModule::new, "SHInventoryPages"),
            new Entry("playerinteract", PlayerInteractModule::new, "WorldGuard"),
            new Entry("entityplace", EntityPlaceModule::new, "WorldGuard"),
            new Entry("kittycannon", KittycannonModule::new),
            new Entry("void", VoidModule::new),
            new Entry("anvilcost", AnvilCostModule::new),
            new Entry("invisibleframes", InvisibleFramesModule::new),
            new Entry("spamkick", SpamKickModule::new),
            new Entry("pets", PetsModule::new),
            new Entry("spawnersafk", SpawnersAfkModule::new, "Essentials"),
            new Entry("mobmoney", MobMoneyModule::new, "Essentials"),
            new Entry("elevage", ElevageModule::new),
            new Entry("eggs", EggsModule::new));

    /**
     * Modules qui étaient des plugins à part : sans section dans le config.yml du serveur, ils tournent avec les
     * réglages du config.yml du jar, comme le faisait le plugin.
     */
    private static final Set<String> ON_BY_DEFAULT = Set.of(
            "sellwandconfirm", "lavawarn", "ambientsounds", "playerinteract", "kittycannon", "entityplace",
            "redstonelimit", "void", "anvilcost", "invisibleframes", "spamkick", "pets", "spawnersafk");

    /**
     * Sous-commandes de /shtweaks, en plus de celle de chaque module actif qui en a une ; chacune a sa permission
     * shtweaks.admin.&lt;sous-commande&gt;.
     */
    private static final List<String> SUBCOMMANDS = List.of("reload", "modules");

    // Lu aussi par PlaceholderAPI, qui peut interroger depuis un autre fil
    private final Map<String, Module> active = Collections.synchronizedMap(new LinkedHashMap<>());
    private Runnable unregisterPlaceholders;
    // config.yml du serveur (avec les valeurs du jar pour les clés absentes) et messages : remplacés d'un bloc par reload
    private volatile YamlConfiguration config;
    private volatile Messages messages;
    private volatile boolean reloading;

    @Override
    public void onEnable() {
        // Chargement à chaud (plugman load) : les permissions de plugin.yml ne sont pas enregistrées toutes seules
        PluginManager pm = getServer().getPluginManager();
        for (org.bukkit.permissions.Permission permission : getPluginMeta().getPermissions()) {
            if (pm.getPermission(permission.getName()) == null) {
                pm.addPermission(permission);
            }
        }
        saveDefaultConfig();
        File messagesFile = new File(getDataFolder(), "messages.yml");
        if (!messagesFile.exists()) {
            saveResource("messages.yml", false);
        }
        // Un fichier illisible n'arrête pas le plugin : les valeurs du jar servent jusqu'au prochain rechargement
        try {
            config = readConfig();
        } catch (IOException | InvalidConfigurationException e) {
            getLogger().severe("config.yml illisible, réglages du jar utilisés : " + firstLine(e));
            config = bundledConfig();
        }
        try {
            messages = Messages.of(FichierConfig.charger(this, "messages.yml"));
        } catch (IOException | InvalidConfigurationException e) {
            getLogger().severe("messages.yml illisible, textes du jar utilisés : " + firstLine(e));
            messages = Messages.bundled(this);
        }
        PluginCommand command = getCommand("shtweaks");
        if (command != null) {
            command.setExecutor(this);
            command.setTabCompleter(this);
        }
        startModules();
        if (getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            unregisterPlaceholders = TweaksExpansion.register(this);
        }
        getLogger().info(active.size() + "/" + ENTRIES.size() + " module(s) actif(s) : " + String.join(", ", active.keySet()));
    }

    @Override
    public void onDisable() {
        if (unregisterPlaceholders != null) {
            unregisterPlaceholders.run();
            unregisterPlaceholders = null;
        }
        stopModules();
    }

    /** Valeur de %shtweaks_&lt;module&gt;_&lt;clé&gt;% : vide si le module est coupé, null s'il n'existe pas ou n'a pas cette clé. */
    String placeholder(Player player, String id, String key) {
        Module module = active.get(id);
        if (module != null) {
            return module.placeholder(player, key);
        }
        return ENTRIES.stream().anyMatch(entry -> entry.id().equals(id)) ? "" : null;
    }

    public Messages messages() {
        return messages;
    }

    /**
     * Remplace (ou ajoute) l'entrée « key » de la section « section » de config.yml, le reste du fichier restant tel
     * qu'il est écrit. Le nouveau texte est écrit à côté puis mis à la place d'un coup : une écriture interrompue
     * (disque plein, arrêt brutal) laisse l'ancien fichier entier. Les droits du fichier sont gardés. Ne recharge rien.
     *
     * @param body lignes de l'entrée sous sa clé, sans indentation
     */
    public void writeConfigEntry(String section, String key, List<String> body)
            throws IOException, InvalidConfigurationException {
        Path file = new File(getDataFolder(), "config.yml").toPath();
        String text = Files.readString(file, StandardCharsets.UTF_8);
        String updated = ConfigEdit.setEntry(text, section, key, body);
        Path temp = file.resolveSibling("config.yml.ecriture");
        try {
            Files.writeString(temp, updated, StandardCharsets.UTF_8);
            try {
                Files.setPosixFilePermissions(temp, Files.getPosixFilePermissions(file));
            } catch (UnsupportedOperationException e) {
                // Système sans droits POSIX (poste Windows) : rien à recopier
            }
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /** Vrai pendant /shtweaks reload : les modules savent qu'ils redémarrent sur un serveur qui tourne. */
    public boolean isReloading() {
        return reloading;
    }

    private YamlConfiguration bundledConfig() {
        var in = getResource("config.yml");
        return in == null ? new YamlConfiguration()
            : YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
    }

    /**
     * config.yml du serveur, lu sans rien avaler : une erreur de syntaxe est relancée. Les options nouvelles du jar y
     * sont ajoutées, sauf dans les sections de contenu et sauf la section d'un module que le fichier n'a pas : un
     * module sans section reste coupé (ou tourne avec les réglages du jar s'il était un plugin à part).
     */
    private YamlConfiguration readConfig() throws IOException, InvalidConfigurationException {
        return FichierConfig.charger(this, "config.yml", contentSections());
    }

    private String[] contentSections() {
        List<String> sections = new ArrayList<>(List.of(
                "modules.ambientsounds.sounds", "modules.void.worlds", "modules.redstonelimit.per-block-types",
                "modules.mobmoney.mobs", "modules.elevage.profiles", "modules.elevage.worlds",
                "modules.elevage.exclusions", "modules.eggs.worlds"));
        File file = new File(getDataFolder(), "config.yml");
        ConfigurationSection bundled = bundledConfig().getConfigurationSection("modules");
        if (file.exists() && bundled != null) {
            YamlConfiguration server = new YamlConfiguration();
            try {
                server.load(file);
            } catch (IOException | InvalidConfigurationException e) {
                // L'erreur remonte avec la vraie lecture
                return sections.toArray(String[]::new);
            }
            for (String id : bundled.getKeys(false)) {
                if (!server.contains("modules." + id, true) && !ON_BY_DEFAULT.contains(id)) {
                    sections.add("modules." + id);
                }
            }
        }
        return sections.toArray(String[]::new);
    }

    private static String firstLine(Exception e) {
        String text = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        // Le nom du fichier est déjà donné à part
        text = text.replaceFirst("^(config|messages)\\.yml : ", "");
        int end = text.indexOf('\n');
        return (end < 0 ? text : text.substring(0, end)).replace("&", "").trim();
    }

    /** Section modules.&lt;id&gt; du serveur, ou celle du jar pour un module qui tourne sans section ; null sinon. */
    private ConfigurationSection sectionOf(String id) {
        String path = "modules." + id;
        if (config.contains(path, true)) {
            return config.getConfigurationSection(path);
        }
        return ON_BY_DEFAULT.contains(id) ? bundledConfig().getConfigurationSection(path) : null;
    }

    private void startModules() {
        for (Entry entry : ENTRIES) {
            ConfigurationSection section = sectionOf(entry.id());
            if (section == null || !section.getBoolean("enabled", ON_BY_DEFAULT.contains(entry.id()))) {
                continue;
            }
            String missing = entry.missingPlugin(getServer().getPluginManager());
            if (missing != null) {
                getLogger().warning("Module " + entry.id() + " coupé : " + missing + " absent.");
                continue;
            }
            try {
                Module module = entry.factory().get();
                module.enable(this, entry.id(), section);
                active.put(entry.id(), module);
            } catch (RuntimeException e) {
                getLogger().severe("Module " + entry.id() + " coupé, erreur au démarrage : " + e);
            }
        }
    }

    private void stopModules() {
        for (Map.Entry<String, Module> module : active.entrySet()) {
            try {
                module.getValue().disable();
            } catch (RuntimeException e) {
                getLogger().warning("Arrêt du module " + module.getKey() + " : " + e);
            }
        }
        active.clear();
    }

    /**
     * /shtweaks reload : config.yml et messages.yml sont lus tous les deux avant que quoi que ce soit change. Si l'un
     * est illisible, aucun module n'est arrêté et la configuration reste celle d'avant.
     */
    private void reload(CommandSender sender) {
        File messagesFile = new File(getDataFolder(), "messages.yml");
        if (!messagesFile.exists()) {
            saveResource("messages.yml", false);
        }
        YamlConfiguration newConfig;
        try {
            newConfig = readConfig();
        } catch (IOException | InvalidConfigurationException e) {
            getLogger().warning("config.yml illisible, configuration inchangée : " + firstLine(e));
            messages.send(sender, "command.reload-error", "file", "config.yml", "error", firstLine(e));
            return;
        }
        Messages newMessages;
        try {
            newMessages = Messages.of(FichierConfig.charger(this, "messages.yml"));
        } catch (IOException | InvalidConfigurationException e) {
            getLogger().warning("messages.yml illisible, configuration inchangée : " + firstLine(e));
            messages.send(sender, "command.reload-error", "file", "messages.yml", "error", firstLine(e));
            return;
        }
        stopModules();
        config = newConfig;
        messages = newMessages;
        reloading = true;
        try {
            startModules();
        } finally {
            reloading = false;
        }
        messages.send(sender, "command.reloaded", "active", String.valueOf(active.size()), "total", String.valueOf(ENTRIES.size()));
    }

    /** Sous-commandes que l'expéditeur a le droit d'utiliser. */
    private List<String> allowed(CommandSender sender) {
        List<String> subcommands = new ArrayList<>(SUBCOMMANDS);
        for (Entry entry : ENTRIES) {
            Module module = active.get(entry.id());
            if (module != null && module.hasCommand()) {
                subcommands.add(entry.id());
            }
        }
        subcommands.removeIf(sub -> !sender.hasPermission("shtweaks.admin." + sub));
        return subcommands;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        List<String> allowed = allowed(sender);
        if (allowed.isEmpty()) {
            messages.send(sender, "command.no-permission");
            return true;
        }
        String action = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "";
        if (!allowed.contains(action)) {
            messages.send(sender, "command.usage-line", "subcommands", String.join("&7|&e", allowed));
            return true;
        }
        switch (action) {
            case "reload" -> reload(sender);
            case "modules" -> {
                messages.send(sender, "command.modules-header");
                for (Entry entry : ENTRIES) {
                    String missing = entry.missingPlugin(getServer().getPluginManager());
                    if (active.containsKey(entry.id())) {
                        messages.send(sender, "command.module-on", "module", entry.id());
                    } else if (missing != null) {
                        messages.send(sender, "command.module-missing", "module", entry.id(), "plugin", missing);
                    } else {
                        messages.send(sender, "command.module-off", "module", entry.id());
                    }
                }
            }
            default -> active.get(action).command(sender, Arrays.copyOfRange(args, 1, args.length));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> options = allowed(sender);
        if (args.length > 1) {
            String action = args[0].toLowerCase(Locale.ROOT);
            Module module = options.contains(action) ? active.get(action) : null;
            options = module == null ? List.of() : module.complete(sender, Arrays.copyOfRange(args, 1, args.length));
        }
        String typed = args[args.length - 1].toLowerCase(Locale.ROOT);
        return options.stream().filter(option -> option.toLowerCase(Locale.ROOT).startsWith(typed)).toList();
    }
}
