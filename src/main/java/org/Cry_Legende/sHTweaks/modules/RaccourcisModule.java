package org.Cry_Legende.sHTweaks.modules;

import org.Cry_Legende.sHTweaks.Module;
import org.Cry_Legende.socle.Variables;
import org.Cry_Legende.socle.ViaSupport;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;

/**
 * Deux raccourcis du joueur. La touche F (échange main principale / secondaire) lance les commandes de la première
 * action dont les conditions (permission, monde, région WorldGuard) sont remplies, et annule l'échange. Le shift + clic
 * droit sur un autre joueur lance les commandes réglées, dans les mondes en liste blanche et hors des régions en liste
 * noire.
 * <p>
 * Les choix des joueurs restent dans leurs données sous l'espace de noms « shfkey » (mode de la touche, phrases d'astuce
 * déjà lues) : ils sont gardés d'un module à l'autre. Les joueurs qui ont coupé la touche sont dans raccourcis/data.yml.
 */
public final class RaccourcisModule extends Module {

    @SuppressWarnings("deprecation")
    private static final NamespacedKey HINT_SEEN = new NamespacedKey("shfkey", "astuce-vue");
    @SuppressWarnings("deprecation")
    private static final NamespacedKey MENU_HINT_SEEN = new NamespacedKey("shfkey", "astuce-menu-vue");
    /** Posée la première fois que la touche ouvre le menu : le joueur la connaît. */
    @SuppressWarnings("deprecation")
    private static final NamespacedKey MENU_USED = new NamespacedKey("shfkey", "menu-ouvert");
    @SuppressWarnings("deprecation")
    private static final NamespacedKey MODE_KEY = new NamespacedKey("shfkey", "mode");

    /** Ce que fait la touche F pour un joueur. */
    enum Mode {
        /** Les commandes « menu-commands » de l'action (le menu d'actions rapides). */
        MENU("menu"),
        /** Les commandes « commands » de l'action (la téléportation). */
        TELEPORTATION("teleportation"),
        /** La touche échange les objets des deux mains, comme sans le serveur. */
        RIEN("rien");

        final String id;

        Mode(String id) {
            this.id = id;
        }

        Mode next() {
            return values()[(ordinal() + 1) % values().length];
        }

        static Mode parse(String text) {
            switch (text.toLowerCase(Locale.ROOT)) {
                case "menu":
                    return MENU;
                case "teleportation":
                case "téléportation":
                case "tp":
                    return TELEPORTATION;
                case "rien":
                case "off":
                case "aucun":
                    return RIEN;
                default:
                    return null;
            }
        }
    }

    /**
     * Une action de la touche F, lue une fois par chargement. « conditions » : placeholders comparés, toutes vraies. « delay » :
     * ticks laissés à un second appui, qui sert alors à autre chose (0 : l'action part tout de suite).
     */
    private record Action(String permission, List<String> worlds, String region, boolean asOp, List<String> commands,
                          List<String> menuCommands, List<String> conditions, int delay) {
    }

    // Réglages de la touche F
    private boolean keyEnabled;
    private List<Action> actions = List.of();
    private boolean menuActive;
    private boolean menuForOldClients;
    /** Première arrivée à partir de laquelle un joueur a le menu sans l'avoir choisi, en millisecondes. */
    private long menuFrom;
    private boolean viaVersion;
    private boolean worldGuard;
    private boolean placeholders;
    /** Appui en attente d'un second (action « attente-ticks »), avec son numéro. */
    private final Map<UUID, Long> waitingPress = new ConcurrentHashMap<>();
    private final AtomicLong presses = new AtomicLong();

    // Réglages du shift + clic droit
    private boolean clickEnabled;
    private boolean debug;
    private List<String> clickWorlds = List.of();
    private List<String> blacklistedRegions = List.of();
    private List<String> playerCommands = List.of();
    private List<String> consoleCommands = List.of();

    // Joueurs qui ont coupé la touche, en mémoire pour ne pas relire data.yml à chaque touche
    private final Set<String> disabledPlayers = ConcurrentHashMap.newKeySet();
    /** Un choix a changé depuis la dernière écriture de la liste. */
    private final AtomicBoolean unsaved = new AtomicBoolean();
    private File dataFile;

    @Override
    protected void load(ConfigurationSection config) {
        worldGuard = plugin.getServer().getPluginManager().isPluginEnabled("WorldGuard");
        viaVersion = plugin.getServer().getPluginManager().isPluginEnabled("ViaVersion");
        placeholders = plugin.getServer().getPluginManager().isPluginEnabled("PlaceholderAPI");

        keyEnabled = config.getBoolean("touche-f.enabled", false);
        List<Action> read = new ArrayList<>();
        ConfigurationSection section = config.getConfigurationSection("touche-f.actions");
        if (keyEnabled && section != null) {
            for (String name : section.getKeys(false)) {
                ConfigurationSection action = section.getConfigurationSection(name);
                if (action == null) {
                    warn("touche-f.actions." + name, "action ignorée, ce n'est pas une section.");
                    continue;
                }
                List<String> conditions = List.copyOf(action.getStringList("si"));
                for (String condition : conditions) {
                    if (!condition.contains(" == ") && !condition.contains(" != ")) {
                        warn("touche-f.actions." + name + ".si", "condition illisible, « A == B » ou « A != B » attendu : " + condition);
                    }
                }
                read.add(new Action(action.getString("permission", "none"), List.copyOf(action.getStringList("world")),
                        action.getString("region", "none"), action.getBoolean("as-op"),
                        List.copyOf(action.getStringList("commands")),
                        action.isList("menu-commands") ? List.copyOf(action.getStringList("menu-commands")) : null,
                        conditions, Math.max(0, action.getInt("attente-ticks", 0))));
            }
        }
        actions = List.copyOf(read);
        menuActive = config.getBoolean("touche-f.menu.actif", true);
        // Écrite sans guillemets, la date arrive déjà lue par le lecteur YAML
        String date = config.get("touche-f.menu.nouveaux-depuis", "") instanceof Date parsed
                ? parsed.toInstant().atZone(ZoneOffset.UTC).toLocalDate().toString() : config.getString("touche-f.menu.nouveaux-depuis", "");
        Long from = startOf(date);
        if (from == null) {
            warn("touche-f.menu.nouveaux-depuis", "date « " + date + " » illisible (AAAA-MM-JJ attendu), téléportation pour tous ceux qui n'ont rien choisi.");
        }
        menuFrom = from == null ? Long.MAX_VALUE : from;
        menuForOldClients = config.getBoolean("touche-f.menu.anciens-clients", true);

        dataFile = new File(plugin.getDataFolder(), "raccourcis/data.yml");
        loadDisabled();

        clickEnabled = config.getBoolean("interaction.enabled", false);
        if (clickEnabled && !worldGuard) {
            warn("interaction.enabled", "WorldGuard absent, le shift + clic droit reste coupé.");
            clickEnabled = false;
        }
        debug = config.getBoolean("interaction.debug", false);
        clickWorlds = list(config, "interaction.whitelist-worlds", List.of("spawn", "SuperiorWorld"));
        blacklistedRegions = list(config, "interaction.blacklist-regions", List.of("1vs1", "minikoth"));
        playerCommands = list(config, "interaction.player-commands", List.of("infos %player%"));
        consoleCommands = list(config, "interaction.console-commands", List.of());
        if (clickEnabled && clickWorlds.isEmpty()) {
            warn("interaction.whitelist-worlds", "liste vide : le shift + clic droit ne marchera dans aucun monde.");
        }
        if (clickEnabled && debug) {
            plugin.getLogger().info("raccourcis : mondes " + String.join(", ", clickWorlds) + " ; régions interdites "
                    + String.join(", ", blacklistedRegions) + " ; commandes joueur " + String.join(", ", playerCommands)
                    + " ; commandes console " + String.join(", ", consoleCommands));
        }
    }

    /** Liste du fichier du module ; la clé absente donne la valeur par défaut, une liste vide reste vide. */
    private static List<String> list(ConfigurationSection config, String key, List<String> fallback) {
        return config.isSet(key) ? List.copyOf(config.getStringList(key)) : fallback;
    }

    // ------------------------------------------------------------------ joueurs qui ont coupé la touche

    private void loadDisabled() {
        if (!dataFile.exists()) {
            return;
        }
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.load(dataFile);
        } catch (IOException | InvalidConfigurationException e) {
            // Le module ne démarre pas : partir d'une liste vide effacerait le choix de tous les joueurs à la première écriture
            throw new IllegalStateException("raccourcis/data.yml illisible", e);
        }
        disabledPlayers.addAll(yaml.getStringList("disabled-players"));
    }

    @Override
    protected void unload() {
        saveDisabled();
    }

    /** Récrit la liste si un choix a changé depuis la dernière écriture. */
    private synchronized void saveDisabled() {
        if (!unsaved.getAndSet(false)) {
            return;
        }
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("disabled-players", new ArrayList<>(disabledPlayers));
        try {
            DataFiles.write(dataFile.toPath(), yaml.saveToString());
        } catch (IOException e) {
            plugin.getLogger().severe("raccourcis : impossible de sauvegarder data.yml : " + e.getMessage());
        }
    }

    private boolean isKeyEnabledFor(Player player) {
        return !disabledPlayers.contains(player.getUniqueId().toString());
    }

    private void setKeyEnabledFor(Player player, boolean enabled) {
        String uuid = player.getUniqueId().toString();
        if (enabled) {
            disabledPlayers.remove(uuid);
        } else {
            disabledPlayers.add(uuid);
        }
        unsaved.set(true);
        Bukkit.getScheduler().runTaskAsynchronously(plugin, this::saveDisabled);
    }

    // ------------------------------------------------------------------ mode de la touche

    /** Le mode du joueur : rien s'il est dans la liste des désactivés, sinon son choix, sinon le mode par défaut. */
    private Mode modeOf(Player player) {
        if (!isKeyEnabledFor(player)) {
            return Mode.RIEN;
        }
        String stored = player.getPersistentDataContainer().get(MODE_KEY, PersistentDataType.STRING);
        Mode mode = stored == null ? null : Mode.parse(stored);
        if (mode == Mode.MENU || mode == Mode.TELEPORTATION) {
            return mode;
        }
        return defaultMode(player);
    }

    /**
     * Mode d'un joueur qui n'a rien choisi : menu rapide s'il est arrivé sur ce serveur à partir de « menu.nouveaux-depuis »,
     * téléportation sinon. « menu.actif: false » : téléportation pour tous.
     */
    private Mode defaultMode(Player player) {
        if (!menuActive || menuFrom == Long.MAX_VALUE) {
            return Mode.TELEPORTATION;
        }
        long first = player.getFirstPlayed();
        return first == 0 || first >= menuFrom ? Mode.MENU : Mode.TELEPORTATION;
    }

    /** Minuit, heure de Paris, au début de ce jour (AAAA-MM-JJ) ; tout le monde pour une date vide, null si elle est illisible. */
    static Long startOf(String date) {
        if (date.isBlank()) {
            return Long.MIN_VALUE;
        }
        try {
            return LocalDate.parse(date.strip()).atStartOfDay(ZoneId.of("Europe/Paris")).toInstant().toEpochMilli();
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** Enregistre le mode : rien passe par la liste des désactivés, menu et téléportation par les données du joueur. */
    private void setMode(Player player, Mode mode) {
        if (mode == Mode.RIEN) {
            if (isKeyEnabledFor(player)) {
                setKeyEnabledFor(player, false);
            }
            return;
        }
        player.getPersistentDataContainer().set(MODE_KEY, PersistentDataType.STRING, mode.id);
        if (!isKeyEnabledFor(player)) {
            setKeyEnabledFor(player, true);
        }
    }

    /** Le client sait afficher un dialogue (1.21.6 et plus). Sans ViaVersion, ou version inconnue : oui. */
    private boolean supportsDialogs(Player player) {
        if (!viaVersion) {
            return true;
        }
        int protocol = ViaSupport.protocol(player);
        return protocol <= 0 || protocol >= 771;
    }

    private String modeName(Mode mode) {
        return text("mode-nom-" + mode.id);
    }

    @Override
    protected String placeholder(Player player, String key) {
        return switch (key) {
            case "is_enabled" -> isKeyEnabledFor(player) ? "true" : "false";
            case "mode" -> modeOf(player).id;
            case "utilisee" -> player.getPersistentDataContainer().has(MENU_USED, PersistentDataType.BYTE) ? "oui" : "non";
            default -> null;
        };
    }

    // ------------------------------------------------------------------ touche F

    @EventHandler
    public void onSwapHand(PlayerSwapHandItemsEvent event) {
        if (!keyEnabled) {
            return;
        }
        Player player = event.getPlayer();
        // Mode « rien » (liste des joueurs désactivés) : on laisse le comportement vanilla
        Mode mode = modeOf(player);
        if (mode == Mode.RIEN) {
            return;
        }
        // Sinon, on applique la logique du module et on annule l'échange vanilla
        event.setCancelled(true);
        for (Action action : actions) {
            if (checkConditions(player, action)) {
                // Menu rapide : les commandes « menu-commands » de l'action si elle en a ; pour un client qui ne sait pas
                // afficher un dialogue, seulement si « anciens-clients » dit que le menu a une version pour lui
                boolean menu = mode == Mode.MENU && action.menuCommands() != null && (menuForOldClients || supportsDialogs(player));
                List<String> commands = menu ? action.menuCommands() : action.commands();
                if (action.delay() == 0 || commands.isEmpty()) {
                    run(player, action, menu, commands);
                } else if (waitingPress.remove(player.getUniqueId()) == null) {
                    // premier appui : un second dans le délai l'annule, le double appui sert à autre chose
                    Long press = presses.incrementAndGet();
                    waitingPress.put(player.getUniqueId(), press);
                    player.getScheduler().runDelayed(plugin, task -> {
                        if (waitingPress.remove(player.getUniqueId(), press) && checkConditions(player, action)) {
                            run(player, action, menu, commands);
                        }
                    }, () -> waitingPress.remove(player.getUniqueId(), press), action.delay());
                }
                break;
            }
        }
    }

    private void run(Player player, Action action, boolean menu, List<String> commands) {
        if (menu && !player.getPersistentDataContainer().has(MENU_USED, PersistentDataType.BYTE)) {
            // une seconde plus tard : le menu qui s'ouvre voit encore un joueur qui découvre la touche
            player.getScheduler().runDelayed(plugin, task -> player.getPersistentDataContainer()
                    .set(MENU_USED, PersistentDataType.BYTE, (byte) 1), null, 20L);
        }
        executeCommands(player, commands, action.asOp());
        if (!commands.isEmpty()) {
            showHintOnce(player, menu);
        }
    }

    /** « A == B » ou « A != B », placeholders permis, majuscules ignorées. Une condition illisible est fausse. */
    static boolean holds(String condition, java.util.function.UnaryOperator<String> values) {
        boolean different = condition.contains(" != ");
        String[] sides = condition.split(different ? " != " : " == ", 2);
        return sides.length == 2 && values.apply(sides[0]).trim().equalsIgnoreCase(values.apply(sides[1]).trim()) != different;
    }

    private boolean checkConditions(Player player, Action action) {
        boolean hasPermission = action.permission().equals("none") || player.hasPermission(action.permission());
        // Une liste de mondes vide ou « none » : tous les mondes
        List<String> worlds = action.worlds();
        boolean isInWorld = worlds.isEmpty() || worlds.contains("none") || worlds.contains(player.getWorld().getName());
        boolean isOpCheck = !action.asOp() || player.isOp();
        boolean isInRegion = action.region().equals("none") || worldGuard && RaccourcisRegions.inRegion(player, action.region());
        return hasPermission && isInWorld && isOpCheck && isInRegion && action.conditions().stream()
                .allMatch(c -> holds(c, text -> placeholders ? Variables.remplacer(player, text) : text));
    }

    private void executeCommands(Player player, List<String> commands, boolean asOp) {
        for (String command : commands) {
            String cmd = command.replace("%player%", player.getName());
            if (asOp) {
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd);
            } else {
                player.chat("/" + cmd);
            }
        }
    }

    /**
     * La première fois qu'une action lance des commandes pour ce joueur, la phrase « astuce » (téléportation) ou
     * « astuce-menu » (menu rapide). Vide : jamais.
     */
    private void showHintOnce(Player player, boolean menu) {
        String key = menu ? "astuce-menu" : "astuce";
        NamespacedKey seen = menu ? MENU_HINT_SEEN : HINT_SEEN;
        if (text(key).isEmpty() || player.getPersistentDataContainer().has(seen, PersistentDataType.BYTE)) {
            return;
        }
        player.getPersistentDataContainer().set(seen, PersistentDataType.BYTE, (byte) 1);
        send(player, key);
    }

    // ------------------------------------------------------------------ shift + clic droit

    @EventHandler
    public void onPlayerInteract(PlayerInteractEntityEvent event) {
        // Cet événement passe pour chaque clic droit sur une entité : main principale, accroupi, joueur cliqué
        if (!clickEnabled || event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Player clicker = event.getPlayer();
        if (!clicker.isSneaking() || !(event.getRightClicked() instanceof Player clicked)) {
            return;
        }
        // Le joueur cliqué doit être un joueur en ligne : on exclut les PNJ
        if (Bukkit.getPlayer(clicked.getUniqueId()) != clicked) {
            return;
        }
        if (!clicker.hasPermission("shtweaks.playerinteract.use")) {
            if (debug) {
                plugin.getLogger().info("raccourcis : " + clicker.getName() + " n'a pas la permission du shift + clic droit.");
            }
            return;
        }
        if (!clickWorlds.contains(clicker.getWorld().getName())) {
            if (debug) {
                plugin.getLogger().info("raccourcis : le monde " + clicker.getWorld().getName() + " n'est pas en liste blanche.");
            }
            return;
        }
        if (inBlacklistedRegion(clicker)) {
            if (debug) {
                plugin.getLogger().info("raccourcis : " + clicker.getName() + " se trouve dans une région interdite.");
            }
            return;
        }
        String target = clicked.getName();
        for (String cmd : playerCommands) {
            String command = cmd.replace("%player%", target);
            if (debug) {
                plugin.getLogger().info("raccourcis : " + clicker.getName() + " lance : " + command);
            }
            clicker.performCommand(command);
        }
        for (String cmd : consoleCommands) {
            String command = cmd.replace("%player%", target);
            if (debug) {
                plugin.getLogger().info("raccourcis : la console lance : " + command);
            }
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command);
        }
        // Annule l'interaction (empêche, par exemple, l'ouverture d'un inventaire)
        event.setCancelled(true);
    }

    private boolean inBlacklistedRegion(Player player) {
        if (blacklistedRegions.isEmpty()) {
            return false;
        }
        try {
            return RaccourcisRegions.inAnyRegion(player, blacklistedRegions);
        } catch (RuntimeException e) {
            plugin.getLogger().log(Level.SEVERE, "raccourcis : erreur de lecture des régions WorldGuard", e);
            return false;
        }
    }

    // ------------------------------------------------------------------ commande d'administration

    @Override
    protected boolean hasCommand() {
        return true;
    }

    /** /shtweaks raccourcis mode &lt;joueur&gt; [menu|teleportation|rien|suivant] : montre ou change le mode d'un joueur. */
    @Override
    protected void command(CommandSender sender, String[] args) {
        if (args.length < 2 || !args[0].equalsIgnoreCase("mode")) {
            send(sender, "usage");
            return;
        }
        Player target = Bukkit.getPlayer(args[1]);
        if (target == null) {
            send(sender, "player-not-found");
            return;
        }
        Mode current = modeOf(target);
        if (args.length < 3) {
            send(sender, "mode-actuel", "player", target.getName(), "mode", modeName(current));
            return;
        }
        String asked = args[2].toLowerCase(Locale.ROOT);
        Mode mode = asked.equals("suivant") || asked.equals("next") ? current.next() : Mode.parse(asked);
        if (mode == null) {
            send(sender, "usage");
            return;
        }
        setMode(target, mode);
        send(sender, "mode-change", "player", target.getName(), "mode", modeName(mode));
    }

    @Override
    protected List<String> complete(CommandSender sender, String[] args) {
        List<String> result = new ArrayList<>();
        if (args.length == 1) {
            result.add("mode");
        } else if (args.length == 2 && args[0].equalsIgnoreCase("mode")) {
            for (Player player : Bukkit.getOnlinePlayers()) {
                result.add(player.getName());
            }
        } else if (args.length == 3 && args[0].equalsIgnoreCase("mode")) {
            result.addAll(List.of("menu", "teleportation", "rien", "suivant"));
        }
        String typed = args[args.length - 1].toLowerCase(Locale.ROOT);
        result.removeIf(candidate -> !candidate.toLowerCase(Locale.ROOT).startsWith(typed));
        return result;
    }
}
