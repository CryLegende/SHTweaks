package org.Cry_Legende.sHTweaks;

import org.Cry_Legende.sHTweaks.modules.AmbientSoundsModule;
import org.Cry_Legende.sHTweaks.modules.AppleTreeModule;
import org.Cry_Legende.sHTweaks.modules.AutoToolModule;
import org.Cry_Legende.sHTweaks.modules.CondenseModule;
import org.Cry_Legende.sHTweaks.modules.CropsLootsModule;
import org.Cry_Legende.sHTweaks.modules.CustomCraftingModule;
import org.Cry_Legende.sHTweaks.modules.DoorsModule;
import org.Cry_Legende.sHTweaks.modules.ElevageModule;
import org.Cry_Legende.sHTweaks.modules.EssentialsLegacyItems;
import org.Cry_Legende.sHTweaks.modules.EssentialsModule;
import org.Cry_Legende.sHTweaks.modules.EssentialsWorldGuard;
import org.Cry_Legende.sHTweaks.modules.IslandQueueModule;
import org.Cry_Legende.sHTweaks.modules.InvitationsModule;
import org.Cry_Legende.sHTweaks.modules.IslandRankModule;
import org.Cry_Legende.sHTweaks.modules.JumpPadsModule;
import org.Cry_Legende.sHTweaks.modules.KittycannonModule;
import org.Cry_Legende.sHTweaks.modules.LavaWarnModule;
import org.Cry_Legende.sHTweaks.modules.MobMoneyModule;
import org.Cry_Legende.sHTweaks.modules.RaccourcisModule;
import org.Cry_Legende.sHTweaks.modules.RecountModule;
import org.Cry_Legende.sHTweaks.modules.RedstoneLimitModule;
import org.Cry_Legende.sHTweaks.modules.RedstoneModule;
import org.Cry_Legende.sHTweaks.modules.RefillModule;
import org.Cry_Legende.sHTweaks.modules.SnowModule;
import org.Cry_Legende.sHTweaks.modules.TrouvaillesModule;
import org.Cry_Legende.sHTweaks.modules.VisitesModule;
import org.Cry_Legende.sHTweaks.modules.VoidModule;
import org.Cry_Legende.socle.FichierConfig;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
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
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class SHTweaks extends JavaPlugin implements TabCompleter {

    // () -> new X() et non X::new : la classe d'un module n'est chargée qu'à son démarrage, jamais quand un plugin
    // qu'il demande manque (ses classes en dépendent)
    private static final List<ModuleType> TYPES = List.of(
            ModuleType.of("doors", () -> new DoorsModule()),
            ModuleType.of("redstone", () -> new RedstoneModule(), "SuperiorSkyblock2"),
            ModuleType.of("redstonelimit", () -> new RedstoneLimitModule()).contents("per-block-types"),
            ModuleType.of("recount", () -> new RecountModule(), "SuperiorSkyblock2"),
            ModuleType.of("islandrank", () -> new IslandRankModule(), "SuperiorSkyblock2"),
            ModuleType.of("invitations", () -> new InvitationsModule(), "SuperiorSkyblock2"),
            ModuleType.of("visites", () -> new VisitesModule(), "SuperiorSkyblock2"),
            ModuleType.of("lavawarn", () -> new LavaWarnModule()),
            ModuleType.of("ambientsounds", () -> new AmbientSoundsModule()).contents("sounds"),
            ModuleType.of("refill", () -> new RefillModule()),
            ModuleType.of("condense", () -> new CondenseModule(), "SHInventoryPages"),
            ModuleType.of("kittycannon", () -> new KittycannonModule()),
            ModuleType.of("void", () -> new VoidModule()).contents("worlds"),
            ModuleType.of("mobmoney", () -> new MobMoneyModule(), "Essentials").contents("mobs"),
            ModuleType.of("elevage", () -> new ElevageModule()).contents("profiles", "worlds", "exclusions"),
            ModuleType.of(RepriseCropsLoots.MODULE, () -> new CropsLootsModule()).contents("crops")
                    .dataFiles(RepriseCropsLoots.LOOTS).retires(RepriseCropsLoots.OLD_FOLDER),
            ModuleType.of("trouvailles", () -> new TrouvaillesModule()).contents("moments", "blocs"),
            ModuleType.of("essentials", () -> new EssentialsModule()).contents(MigrationEssentials.CONTENTS.toArray(String[]::new)),
            // Modules classiques qui ont repris le travail d'un plugin : tant qu'il est installé, le module reste coupé
            ModuleType.of("raccourcis", () -> new RaccourcisModule()).contents("touche-f.actions").retires("SHFKey"),
            ModuleType.of("jumppads", () -> new JumpPadsModule()).retires("SHJumpPads"),
            ModuleType.of("autotool", () -> new AutoToolModule()).contents("worlds.list", "block-blacklist")
                    .retires("SHAutoTool"),
            ModuleType.of("customcrafting", () -> new CustomCraftingModule())
                    .contents("recettes-desactivees", "crafts-bloques", "recettes").retires("SHCustomCrafting"),
            ModuleType.of("islandqueue", () -> new IslandQueueModule(), "SuperiorSkyblock2").retires("SHIslandQueue"),
            ModuleType.of("snow", () -> new SnowModule()).contents("worlds").retires("SHSnow"),
            ModuleType.of("appletree", () -> new AppleTreeModule()).contents("drops.*.items").retires("SHAppleTree"));

    /** Sous-commandes de /shtweaks, en plus de celle de chaque module actif qui en a une. */
    private static final List<String> SUBCOMMANDS = List.of("reload", "modules");

    /** Commande d'un ancien plugin devenue alias de /shtweaks : elle mène à la commande de ce module. */
    private static final Map<String, String> MODULE_ALIASES = Map.of("shcropsloots", RepriseCropsLoots.MODULE);

    // Lu aussi par PlaceholderAPI, qui peut interroger depuis un autre fil
    private final Map<String, Module> active = Collections.synchronizedMap(new LinkedHashMap<>());
    // Pourquoi un module ne tourne pas : clé de message command.module-* et ses remplacements
    private final Map<String, String[]> stopped = new ConcurrentHashMap<>();
    private Runnable unregisterPlaceholders;
    private volatile Messages messages;
    private volatile boolean reloading;
    // Ancien config.yml quand ses modules n'ont pas pu être déplacés : les modules y restent lus
    private volatile YamlConfiguration legacy;
    // Pourquoi les anciens modules et plugins n'ont pas pu être rangés dans essentials.yml, null s'ils l'ont été
    private volatile String essentialsFailure;
    private volatile boolean legacyItemsInstalled;

    /**
     * Avant tous les autres plugins : les réglages sont rangés dans leurs fichiers (modules/, puis essentials.yml), et la
     * relecture des objets d'avant 1.20.5 est branchée avant que d'autres plugins ne relisent les leurs.
     */
    @Override
    public void onLoad() {
        legacy = MigrationModules.run(this, TYPES.stream().map(ModuleType::id).toList());
        essentialsFailure = legacy == null ? MigrationEssentials.run(this)
                : "config.yml n'a pas pu être rangé dans modules/ (voir plus haut)";
        if (essentialsFailure == null) {
            installLegacyItems();
        }
    }

    /** Branche la relecture des anciens objets si essentials.yml le veut et que SHGardeFous, qui fait la même chose, n'est plus là. */
    private void installLegacyItems() {
        if (!legacyItemsInstalled && legacyItemsWanted() && !MigrationEssentials.jarPresent(
                getDataFolder().toPath().toAbsolutePath().getParent(), "SHGardeFous")) {
            legacyItemsInstalled = EssentialsLegacyItems.install(this);
        }
    }

    /** legacyitems.enabled de modules/essentials.yml, lu à plat : le module n'est pas encore démarré. */
    private boolean legacyItemsWanted() {
        File file = new File(getDataFolder(), ModuleFiles.fileName("essentials"));
        try {
            YamlConfiguration yaml = new YamlConfiguration();
            if (file.exists()) {
                yaml.load(file);
                return yaml.getBoolean("legacyitems.enabled", true);
            }
            return true;
        } catch (IOException | InvalidConfigurationException e) {
            return false;
        }
    }

    @Override
    public void onEnable() {
        // Chargement à chaud : les permissions de plugin.yml ne sont pas enregistrées toutes seules
        PluginManager pm = getServer().getPluginManager();
        for (org.bukkit.permissions.Permission permission : getPluginMeta().getPermissions()) {
            if (pm.getPermission(permission.getName()) == null) {
                pm.addPermission(permission);
            }
        }
        boolean takenOver = pm.getPlugin(RepriseCropsLoots.OLD_FOLDER) != null || RepriseCropsLoots.run(this);
        // Un module qui reprend un ancien plugin : sa reprise est faite avant qu'il démarre, et ratée il reste coupé
        Map<String, Reprise.Spec> failed = new LinkedHashMap<>();
        for (Reprise.Spec spec : RepriseSpecs.ALL) {
            if (pm.getPlugin(spec.folder()) != null) {
                continue;
            }
            if (legacy != null && spec.module().equals("raccourcis")) {
                getLogger().severe("raccourcis : reprise impossible tant que config.yml n'est pas rangé dans modules/ ; "
                        + "le module reste coupé.");
                failed.put(spec.module(), spec);
            } else if (!Reprise.run(Reprise.Context.of(this), spec)) {
                failed.put(spec.module(), spec);
            }
        }
        readCommon();
        try {
            messages = Messages.of(FichierConfig.charger(this, "messages.yml"));
        } catch (IOException | InvalidConfigurationException e) {
            getLogger().severe("messages.yml illisible, textes du jar utilisés : " + firstLine(e));
            messages = Messages.bundled(this);
        }
        // /snow par l'interface de commandes de Paper, comme /snow de WorldEdit avec lequel elle doit cohabiter
        getLifecycleManager().registerEventHandler(io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents.COMMANDS,
                event -> SnowCommand.register(this, event.registrar()));
        PluginCommand command = getCommand("shtweaks");
        if (command != null) {
            command.setExecutor(this);
            command.setTabCompleter(this);
        }
        if (pm.isPluginEnabled("WorldGuard")) {
            // Avant les modules et les joueurs : une session WorldGuard ne reçoit un gestionnaire qu'à sa création
            EssentialsWorldGuard.register(this);
        }
        for (ModuleType type : TYPES) {
            if (!takenOver && type.id().equals(RepriseCropsLoots.MODULE)) {
                stopped.put(type.id(), new String[]{"command.module-error", "file", "plugins/" + RepriseCropsLoots.OLD_FOLDER});
                continue;
            }
            if (failed.containsKey(type.id())) {
                stopped.put(type.id(), new String[]{"command.module-error", "file", "plugins/" + failed.get(type.id()).folder()});
                continue;
            }
            try {
                restart(type, read(type));
            } catch (IOException | InvalidConfigurationException e) {
                getLogger().severe(ModuleFiles.fileName(type.id()) + " illisible, module " + type.id()
                        + " coupé jusqu'à /shtweaks reload " + type.id() + " : " + firstLine(e));
                stopped.put(type.id(), new String[]{"command.module-error", "file", fileOf(e, type)});
            } catch (RetiredPluginException e) {
                logRetired(type, e.getMessage());
            }
        }
        for (String unknown : unknownFiles()) {
            getLogger().warning(ModuleFiles.FOLDER + "/" + unknown + " : aucun module de ce nom, fichier ignoré.");
        }
        if (pm.isPluginEnabled("PlaceholderAPI")) {
            unregisterPlaceholders = TweaksExpansion.register(this);
        }
        getLogger().info(active.size() + "/" + TYPES.size() + " module(s) actif(s) : " + String.join(", ", active.keySet()));
    }

    @Override
    public void onDisable() {
        if (unregisterPlaceholders != null) {
            unregisterPlaceholders.run();
            unregisterPlaceholders = null;
        }
        if (getServer().getPluginManager().isPluginEnabled("WorldGuard")) {
            EssentialsWorldGuard.unregister();
        }
        List<String> ids = new ArrayList<>(active.keySet());
        Collections.reverse(ids);
        for (String id : ids) {
            stop(id, false);
        }
        if (legacyItemsInstalled) {
            legacyItemsInstalled = false;
            EssentialsLegacyItems.uninstall();
        }
    }

    /** Valeur de %shtweaks_&lt;module&gt;_&lt;clé&gt;% : vide si le module est coupé, null s'il n'existe pas ou n'a pas cette clé. */
    String placeholder(Player player, String id, String key) {
        Module module = active.get(id);
        if (module != null) {
            return module.placeholder(player, key);
        }
        return type(id) != null ? "" : null;
    }

    public Messages messages() {
        return messages;
    }

    /** Le module actif de ce nom, ou null s'il est coupé. */
    public Module activeModule(String id) {
        return active.get(id);
    }

    /** Vrai pendant /shtweaks reload : les modules savent qu'ils redémarrent sur un serveur qui tourne. */
    public boolean isReloading() {
        return reloading;
    }

    /**
     * Remplace (ou ajoute) l'entrée « key » de la section « section » du fichier d'un module, le reste du fichier
     * restant tel qu'il est écrit. Le nouveau texte est écrit à côté puis mis à la place d'un coup : une écriture
     * interrompue (disque plein, arrêt brutal) laisse l'ancien fichier entier. Les droits du fichier sont gardés.
     * Ne recharge rien.
     *
     * @param body lignes de l'entrée sous sa clé, sans indentation
     */
    public void writeModuleEntry(String module, String section, String key, List<String> body)
            throws IOException, InvalidConfigurationException {
        if (legacy != null) {
            writeEntry(new File(getDataFolder(), "config.yml").toPath(), "modules." + module + "." + section, key, body);
        } else {
            writeEntry(new File(getDataFolder(), ModuleFiles.fileName(module)).toPath(), section, key, body);
        }
    }

    /** Retire l'entrée « key » de la section « section » du fichier d'un module (voir {@link #writeModuleEntry}). */
    public void removeModuleEntry(String module, String section, String key)
            throws IOException, InvalidConfigurationException {
        if (legacy != null) {
            writeEntry(new File(getDataFolder(), "config.yml").toPath(), "modules." + module + "." + section, key, null);
        } else {
            writeEntry(new File(getDataFolder(), ModuleFiles.fileName(module)).toPath(), section, key, null);
        }
    }

    private static void writeEntry(Path file, String section, String key, List<String> body)
            throws IOException, InvalidConfigurationException {
        String text = Files.readString(file, StandardCharsets.UTF_8);
        String updated = body == null ? ConfigEdit.removeEntry(text, section, key) : ConfigEdit.setEntry(text, section, key, body);
        Path temp = file.resolveSibling(file.getFileName() + ".ecriture");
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

    // ------------------------------------------------------------------------------------------------ modules

    /** Un module qui a pris la place d'un plugin encore installé : il ne tourne pas et son fichier n'est pas créé. */
    private static final class RetiredPluginException extends Exception {
        RetiredPluginException(String plugin) {
            super(plugin);
        }
    }

    private ModuleType type(String id) {
        for (ModuleType type : TYPES) {
            if (type.id().equals(id)) {
                return type;
            }
        }
        return null;
    }

    /** Lit le fichier du module et ses fichiers de données, sans rien changer à ce qui tourne. */
    private YamlConfiguration read(ModuleType type)
            throws IOException, InvalidConfigurationException, RetiredPluginException {
        String retired = type.retiredPluginPresent(getServer().getPluginManager());
        if (retired != null) {
            throw new RetiredPluginException(retired);
        }
        if (type.id().equals("essentials") && essentialsFailure != null) {
            // Corrigé depuis : la reprise des anciens fichiers est refaite, ce qui rallume le module si elle réussit
            essentialsFailure = MigrationEssentials.run(this);
            if (essentialsFailure != null) {
                throw new InvalidConfigurationException("anciens fichiers non repris : " + essentialsFailure);
            }
            installLegacyItems();
        }
        YamlConfiguration config = ModuleFiles.read(this, type, legacy);
        for (String data : type.dataFiles()) {
            ModuleFiles.check(this, data);
        }
        return config;
    }

    /** Arrête le module s'il tourne, puis le relance avec ce fichier s'il est activé et que ses plugins sont là. */
    private void restart(ModuleType type, YamlConfiguration config) {
        String id = type.id();
        boolean enabled = config.getBoolean("enabled");
        String missing = type.missingPlugin(getServer().getPluginManager());
        stop(id, enabled && missing == null);
        stopped.remove(id);
        if (!enabled) {
            stopped.put(id, new String[]{"command.module-off"});
            return;
        }
        if (missing != null) {
            getLogger().warning("Module " + id + " coupé : " + missing + " absent.");
            stopped.put(id, new String[]{"command.module-missing", "plugin", missing});
            return;
        }
        try {
            Module module = type.factory().get();
            module.start(this, id, config);
            active.put(id, module);
        } catch (RuntimeException | LinkageError e) {
            getLogger().severe("Module " + id + " coupé, erreur au démarrage : " + e);
            stopped.put(id, new String[]{"command.module-failed"});
        }
    }

    /** @param restarting vrai si le module est relancé aussitôt */
    private void stop(String id, boolean restarting) {
        Module module = active.remove(id);
        if (module != null) {
            try {
                module.stop(restarting);
            } catch (RuntimeException e) {
                getLogger().warning("Arrêt du module " + id + " : " + e);
            }
        }
    }

    private void logRetired(ModuleType type, String plugin) {
        getLogger().warning("Module " + type.id() + " coupé : " + plugin + " est encore installé (ses fichiers seront"
                + " repris au premier démarrage sans lui).");
        stopped.put(type.id(), new String[]{"command.module-retired", "plugin", plugin});
    }

    /** Fichiers de modules/ qui ne sont à aucun module. */
    private List<String> unknownFiles() {
        File[] files = new File(getDataFolder(), ModuleFiles.FOLDER).listFiles((dir, name) -> name.endsWith(".yml"));
        List<String> unknown = new ArrayList<>();
        if (files != null) {
            for (File file : files) {
                if (type(file.getName().substring(0, file.getName().length() - 4)) == null) {
                    unknown.add(file.getName());
                }
            }
        }
        Collections.sort(unknown);
        return unknown;
    }

    /** config.yml : le commun. Rien n'y est lu par les modules ; ses options nouvelles y arrivent. */
    private void readCommon() {
        try {
            FichierConfig.charger(this, "config.yml");
        } catch (IOException | InvalidConfigurationException e) {
            getLogger().severe("config.yml illisible : " + firstLine(e));
        }
    }

    /** Fichier nommé par une erreur de lecture : celui du module, ou l'un de ses fichiers de données. */
    private static String fileOf(Exception e, ModuleType type) {
        String message = String.valueOf(e.getMessage());
        for (String data : type.dataFiles()) {
            if (message.startsWith(data + " : ")) {
                return data;
            }
        }
        return ModuleFiles.fileName(type.id());
    }

    private static final Pattern YAML_LINE = Pattern.compile("line (\\d+), column \\d+");

    /** L'erreur en une ligne, avec le numéro de la ligne fautive quand le lecteur YAML le donne. */
    private static String firstLine(Exception e) {
        String text = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        // Le nom du fichier est déjà donné à part
        text = text.replaceFirst("^[A-Za-z0-9_./-]+\\.yml : ", "");
        int end = text.indexOf('\n');
        String first = (end < 0 ? text : text.substring(0, end)).replace("&", "").trim();
        Matcher line = YAML_LINE.matcher(text);
        return line.find() ? first + " (ligne " + line.group(1) + ")" : first;
    }

    // ------------------------------------------------------------------------------------------------ rechargement

    /**
     * /shtweaks reload : relit config.yml, messages.yml et le fichier de chaque module. Un fichier illisible ne
     * change rien à ce qu'il règle : messages.yml garde ses textes, un module garde ses réglages (et tourne ou reste
     * coupé comme avant) ; tous les autres sont relancés avec leur fichier.
     */
    private void reloadAll(CommandSender sender) {
        List<String[]> errors = new ArrayList<>();
        try {
            FichierConfig.charger(this, "config.yml");
        } catch (IOException | InvalidConfigurationException e) {
            errors.add(new String[]{"config.yml", firstLine(e)});
        }
        if (legacy != null) {
            try {
                YamlConfiguration reread = new YamlConfiguration();
                reread.load(new File(getDataFolder(), "config.yml"));
                legacy = reread;
            } catch (IOException | InvalidConfigurationException e) {
                // Erreur déjà notée ci-dessus : les modules gardent les réglages lus avant
            }
        }
        Messages newMessages = null;
        try {
            newMessages = Messages.of(FichierConfig.charger(this, "messages.yml"));
        } catch (IOException | InvalidConfigurationException e) {
            errors.add(new String[]{"messages.yml", firstLine(e)});
        }
        Map<ModuleType, YamlConfiguration> configs = new LinkedHashMap<>();
        for (ModuleType type : TYPES) {
            try {
                configs.put(type, read(type));
            } catch (IOException | InvalidConfigurationException e) {
                getLogger().warning(fileOf(e, type) + " illisible, module " + type.id() + " inchangé : " + firstLine(e));
                errors.add(new String[]{fileOf(e, type), firstLine(e)});
            } catch (RetiredPluginException e) {
                stopped.put(type.id(), new String[]{"command.module-retired", "plugin", e.getMessage()});
            }
        }
        if (newMessages != null) {
            messages = newMessages;
        }
        reloading = true;
        try {
            configs.forEach(this::restart);
        } finally {
            reloading = false;
        }
        for (String[] error : errors) {
            messages.send(sender, "command.file-error", "file", error[0], "error", error[1]);
        }
        messages.send(sender, "command.reloaded", "active", String.valueOf(active.size()), "total", String.valueOf(TYPES.size()));
    }

    /** /shtweaks reload &lt;module&gt; : relit le seul fichier du module, qui garde ses réglages s'il est illisible. */
    public void reloadModule(CommandSender sender, String id) {
        // Une fonction d'essentials (ancien module ou plugin) : c'est essentials qui se relit
        // playerinteract est devenu le shift + clic droit du module raccourcis
        ModuleType type = type(EssentialsModule.featureNames().contains(id) ? "essentials"
                : id.equals("playerinteract") ? "raccourcis" : id);
        id = type == null ? id : type.id();
        if (type == null) {
            messages.send(sender, "command.unknown-module", "module", id);
            return;
        }
        YamlConfiguration config;
        try {
            config = read(type);
        } catch (IOException | InvalidConfigurationException e) {
            getLogger().warning(fileOf(e, type) + " illisible, module " + id + " inchangé : " + firstLine(e));
            messages.send(sender, "command.file-error", "file", fileOf(e, type), "error", firstLine(e));
            return;
        } catch (RetiredPluginException e) {
            stopped.put(id, new String[]{"command.module-retired", "plugin", e.getMessage()});
            messages.send(sender, "command.module-retired", "module", id, "plugin", e.getMessage());
            return;
        }
        reloading = true;
        try {
            restart(type, config);
        } finally {
            reloading = false;
        }
        state(sender, type);
    }

    /** Une ligne d'état du module. */
    private void state(CommandSender sender, ModuleType type) {
        if (active.containsKey(type.id())) {
            messages.send(sender, "command.module-on", "module", type.id());
            return;
        }
        String[] why = stopped.getOrDefault(type.id(), new String[]{"command.module-off"});
        String[] replacements = new String[why.length + 1];
        replacements[0] = "module";
        replacements[1] = type.id();
        System.arraycopy(why, 1, replacements, 2, why.length - 1);
        messages.send(sender, why[0], replacements);
    }

    // ------------------------------------------------------------------------------------------------ commande

    /** Sous-commandes que l'expéditeur a le droit d'utiliser. */
    private List<String> allowed(CommandSender sender) {
        List<String> subcommands = new ArrayList<>(SUBCOMMANDS);
        for (ModuleType type : TYPES) {
            Module module = active.get(type.id());
            if (module != null) {
                subcommands.addAll(module.subcommands());
            }
        }
        subcommands.removeIf(sub -> !sender.hasPermission("shtweaks.admin." + sub));
        return subcommands;
    }

    /** Arguments de /shtweaks, l'alias d'un module (/shcropsloots ...) remis en /shtweaks &lt;module&gt; .... */
    private static String[] arguments(String label, String[] args) {
        String used = label.toLowerCase(Locale.ROOT);
        used = used.substring(used.indexOf(':') + 1);
        String module = MODULE_ALIASES.get(used);
        if (module == null) {
            return args;
        }
        String[] full = new String[args.length + 1];
        full[0] = module;
        System.arraycopy(args, 0, full, 1, args.length);
        return full;
    }

    /** Module actif qui tient la sous-commande « sub » (son nom, ou celui d'une de ses fonctions). */
    private Module moduleOf(String sub) {
        for (Module module : new ArrayList<>(active.values())) {
            if (module.subcommands().contains(sub)) {
                return module;
            }
        }
        return null;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!command.getName().equalsIgnoreCase("shtweaks")) {
            // Commande d'un module coupé (/kittycannon...)
            messages.send(sender, "command.no-permission");
            return true;
        }
        args = arguments(label, args);
        String action = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "";
        // Ouverte à tous (le clic d'un message) : le module vérifie le droit du joueur
        Module open = args.length > 1 ? moduleOf(action) : null;
        if (open != null) {
            String[] rest = Arrays.copyOfRange(args, 1, args.length);
            if (open.open(action, rest)) {
                open.command(action, sender, rest);
                return true;
            }
        }
        List<String> allowed = allowed(sender);
        if (allowed.isEmpty()) {
            messages.send(sender, "command.no-permission");
            return true;
        }
        if (!allowed.contains(action)) {
            messages.send(sender, "command.usage-line", "subcommands", String.join("&7|&e", allowed));
            return true;
        }
        switch (action) {
            case "reload" -> {
                if (args.length > 1) {
                    reloadModule(sender, args[1].toLowerCase(Locale.ROOT));
                } else {
                    reloadAll(sender);
                }
            }
            case "modules" -> {
                messages.send(sender, "command.modules-header");
                for (ModuleType type : TYPES) {
                    state(sender, type);
                }
            }
            default -> {
                Module module = moduleOf(action);
                if (module != null) {
                    module.command(action, sender, Arrays.copyOfRange(args, 1, args.length));
                }
            }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!command.getName().equalsIgnoreCase("shtweaks")) {
            return List.of();
        }
        args = arguments(alias, args);
        List<String> options = allowed(sender);
        if (args.length > 1) {
            String action = args[0].toLowerCase(Locale.ROOT);
            if (args.length == 2 && action.equals("reload") && options.contains("reload")) {
                options = TYPES.stream().map(ModuleType::id).toList();
            } else {
                Module module = options.contains(action) ? moduleOf(action) : null;
                options = module == null ? List.of() : module.complete(action, sender, Arrays.copyOfRange(args, 1, args.length));
            }
        }
        String typed = args[args.length - 1].toLowerCase(Locale.ROOT);
        return options.stream().filter(option -> option.toLowerCase(Locale.ROOT).startsWith(typed)).toList();
    }
}
