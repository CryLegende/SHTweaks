package org.Cry_Legende.sHTweaks.modules;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.Cry_Legende.sHTweaks.Module;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * Trouvailles (modules/trouvailles.yml) : ce que le hasard du jeu donne déjà se voit et s'entend. Un minerai sorti d'un générateur
 * et cassé par un joueur ({@link TrouvaillesIles} pour la lave et l'eau, {@link TrouvaillesGenerateur} pour le bloc générateur), un
 * objet caché dans une récolte (module cropsloots). Le module ne donne rien et ne change aucune chance.
 *
 * <p>La réponse suit la vraie chance de la trouvaille : la première ligne de « seuils » qui la couvre donne le {@link Moment} joué,
 * et une chance plus haute que toutes les lignes ne dit rien. Un générateur temporaire qui sort du charbon un bloc sur cinq se tait
 * donc tout seul, et un minerai ajouté à un niveau sonne sans rien régler ici.</p>
 *
 * <p>Une trouvaille arrive sur le fil du monde du joueur. Chacun éteint ou rallume le tout dans /settings ; son choix est gardé
 * sur lui.</p>
 */
public final class TrouvaillesModule extends Module {

    /** Une trouvaille dont la chance est au plus « chance » pour cent joue ce moment. */
    record Step(double chance, Moment moment) {
    }

    /** Les trouvailles récentes d'un joueur. Lu et changé sous son propre verrou. */
    private static final class Luck {
        long last;
        int streak;
    }

    private static final int MAX_STREAK = 7;

    private static volatile TrouvaillesModule running;

    private NamespacedKey choiceKey;
    private boolean defaultOn;
    private List<Step> steps = List.of();
    private Map<String, Moment> moments = Map.of();
    private Map<Material, TextColor> blocks = Map.of();
    private long streakMillis;
    private MomentPlayer stage;
    private final List<Listener> sources = new ArrayList<>();
    private final Map<UUID, Luck> lucks = new ConcurrentHashMap<>();
    private final Map<Material, Component> names = new ConcurrentHashMap<>();

    // Donné par /shtweaks trouvailles stats
    private long startedAt;
    private final Map<String, LongAdder> played = new ConcurrentHashMap<>();
    private final LongAdder silent = new LongAdder();
    private final LongAdder nanos = new LongAdder();

    @Override
    protected void load(ConfigurationSection config) {
        choiceKey = new NamespacedKey(plugin, "trouvailles");
        defaultOn = config.getBoolean("allume", true);
        streakMillis = (long) (Math.max(0, config.getDouble("suite-secondes", 12)) * 1000);
        moments = moments(config.getConfigurationSection("moments"));
        steps = steps(config.getStringList("seuils"));
        blocks = blocks(config.getConfigurationSection("blocs"));
        stage = new MomentPlayer(enabled("packetevents"));
        if (enabled("SuperiorSkyblock2")) {
            source("SuperiorSkyblock2", () -> new TrouvaillesIles(this));
        }
        if (enabled("EliteGenerator")) {
            source("EliteGenerator", () -> new TrouvaillesGenerateur(this));
        }
        startedAt = System.nanoTime();
        repeat(stage::tick, 1L, 1L);
        running = this;
    }

    private boolean enabled(String name) {
        return plugin.getServer().getPluginManager().isPluginEnabled(name);
    }

    /** Un générateur dont le plugin a changé ne coupe que ses propres minerais. */
    private void source(String name, java.util.function.Supplier<Listener> create) {
        try {
            Listener source = create.get();
            plugin.getServer().getPluginManager().registerEvents(source, plugin);
            sources.add(source);
        } catch (LinkageError | RuntimeException e) {
            plugin.getLogger().warning("Module trouvailles : les minerais de " + name + " ne diront rien (" + e + ").");
        }
    }

    private Map<String, Moment> moments(ConfigurationSection section) {
        Map<String, Moment> read = new LinkedHashMap<>();
        for (String name : section == null ? List.<String>of() : section.getKeys(false)) {
            ConfigurationSection one = section.getConfigurationSection(name);
            try {
                if (one != null) {
                    read.put(name, Moment.read(name, one, problem -> warn("moments." + name, problem)));
                }
            } catch (IllegalArgumentException e) {
                warn("moments." + name, e.getMessage() + ", moment ignoré.");
            }
        }
        return read;
    }

    private List<Step> steps(List<String> lines) {
        List<Step> read = new ArrayList<>();
        for (String line : lines) {
            String[] x = line.trim().split("\\s+");
            Moment moment = x.length == 2 ? moments.get(x[1]) : null;
            try {
                if (moment == null) {
                    throw new IllegalArgumentException("« chance moment » attendu, avec un moment de la section moments");
                }
                read.add(new Step(Moment.number(x[0]), moment));
            } catch (IllegalArgumentException e) {
                warn("seuils", "« " + line + " » ignoré : " + e.getMessage() + ".");
            }
        }
        read.sort(Comparator.comparingDouble(Step::chance));
        return List.copyOf(read);
    }

    private Map<Material, TextColor> blocks(ConfigurationSection section) {
        Map<Material, TextColor> read = new HashMap<>();
        for (String name : section == null ? List.<String>of() : section.getKeys(false)) {
            Material type = Material.matchMaterial(name);
            TextColor color = TextColor.fromHexString(section.getString(name, ""));
            if (type == null || color == null) {
                warn("blocs." + name, type == null ? "bloc inconnu, ignoré." : "couleur « #rrggbb » attendue, blanc utilisé.");
            }
            if (type != null) {
                read.put(type, color == null ? NamedTextColor.WHITE : color);
            }
        }
        return read;
    }

    @Override
    protected void unload() {
        if (running == this) {
            running = null;
        }
        sources.forEach(HandlerList::unregisterAll);
        sources.clear();
        if (stage != null) {
            stage.flush();
        }
        lucks.clear();
        if (nanos.sum() > 0) {
            plugin.getLogger().info("trouvailles : " + stats());
        }
    }

    // --- Une trouvaille

    /** Vrai si ce bloc compte comme une trouvaille. */
    boolean listed(Material type) {
        return blocks.containsKey(type);
    }

    /** Vrai si une trouvaille de cette chance, en pour cent, est assez rare pour une réponse. */
    boolean answers(double chance) {
        return step(steps, chance) != null;
    }

    /** Un joueur vient de casser un bloc que son générateur avait « chance » pour cent de sortir. */
    void mined(Player player, Block block, double chance) {
        Material type = block.getType();
        TextColor color = blocks.get(type);
        if (color != null) {
            found(player, block.getLocation().add(0.5, 0.5, 0.5), chance, color, name(block, type));
        }
    }

    /** Ce que donne le bloc à une pioche en diamant (« Fer brut »), dans la langue du joueur ; le bloc lui-même s'il ne donne rien. */
    private Component name(Block at, Material type) {
        return names.computeIfAbsent(type, t -> {
            BlockState state = t.createBlockData().createBlockState().copy(at.getLocation());
            for (ItemStack drop : state.getDrops(new ItemStack(Material.DIAMOND_PICKAXE))) {
                return Component.translatable(drop.getType());
            }
            return Component.translatable(t);
        });
    }

    /** Pour un autre module : ce joueur vient de trouver un objet qu'il avait « chance » pour cent d'avoir. */
    static void tell(Player player, Location where, double chance, Component name) {
        TrouvaillesModule module = running;
        if (module != null) {
            module.found(player, where, chance, NamedTextColor.AQUA, name);
        }
    }

    private void found(Player player, Location where, double chance, TextColor color, Component name) {
        Step step = step(steps, chance);
        if (step == null || player.getGameMode() == GameMode.CREATIVE || !isOn(player)) {
            return;
        }
        long started = System.nanoTime();
        Luck luck = lucks.computeIfAbsent(player.getUniqueId(), id -> new Luck());
        double pitch;
        synchronized (luck) {
            long since = System.currentTimeMillis() - luck.last;
            if (tooSoon(since, step.moment().restMillis(), luck.streak)) {
                silent.increment();
                return;
            }
            // deux minerais qui se suivent de près : la note monte d'un ton
            luck.streak = since <= streakMillis ? Math.min(luck.streak + 1, MAX_STREAK) : 0;
            luck.last = System.currentTimeMillis();
            pitch = pitch(luck.streak);
        }
        stage.play(player, step.moment(), where, pitch, color, name);
        played.computeIfAbsent(step.moment().name(), key -> new LongAdder()).increment();
        nanos.add(System.nanoTime() - started);
    }

    /** Le moment d'une chance : la première ligne qui la couvre, null si elle est trop courante pour qu'on en parle. */
    static Step step(List<Step> steps, double chance) {
        for (Step step : steps) {
            if (chance <= step.chance()) {
                return step;
            }
        }
        return null;
    }

    /** Le repos d'un moment s'allonge à chaque trouvaille de suite : un mur de générateurs ne sonne pas sans arrêt. */
    static boolean tooSoon(long sinceLast, long rest, int streak) {
        return sinceLast < rest * (1 + streak);
    }

    static double pitch(int streak) {
        return Math.pow(2, 2 * streak / 12.0);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        lucks.remove(event.getPlayer().getUniqueId());
    }

    // --- Le choix du joueur

    private boolean isOn(Player player) {
        Byte choice = player.getPersistentDataContainer().get(choiceKey, PersistentDataType.BYTE);
        return choice == null ? defaultOn : choice != 0;
    }

    /** Allume ou éteint les trouvailles d'un joueur : son choix est gardé sur lui, même si « allume » change ensuite. */
    private void setOn(Player player, boolean on) {
        player.getPersistentDataContainer().set(choiceKey, PersistentDataType.BYTE, on ? (byte) 1 : (byte) 0);
        send(player, on ? "enabled" : "disabled");
    }

    @Override
    protected String placeholder(Player player, String key) {
        return key.equals("status") ? isOn(player) ? "enabled" : "disabled" : null;
    }

    // --- /shtweaks trouvailles

    @Override
    protected boolean hasCommand() {
        return true;
    }

    @Override
    protected void command(CommandSender sender, String[] args) {
        String action = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "";
        if (action.equals("stats") && args.length == 1) {
            send(sender, "stats", "stats", stats());
            return;
        }
        boolean play = action.equals("essai") && (args.length == 3 || args.length == 4);
        if (!play && (args.length != 2 || !List.of("on", "off", "toggle").contains(action))) {
            send(sender, "usage", "moments", String.join("&7|&e", moments.keySet()));
            return;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) {
            send(sender, "player-not-found", "player", args[1]);
            return;
        }
        if (play) {
            Moment moment = moments.get(args[2].toLowerCase(Locale.ROOT));
            if (moment == null) {
                send(sender, "usage", "moments", String.join("&7|&e", moments.keySet()));
                return;
            }
            Material shown = args.length == 4 ? Material.matchMaterial(args[3]) : null;
            Material block = shown != null && shown.isBlock() ? shown : Material.DIAMOND_ORE;
            Location eye = target.getEyeLocation();
            stage.play(target, moment, eye.add(eye.getDirection().multiply(2.5)), 1, blocks.getOrDefault(block, NamedTextColor.WHITE),
                    name(target.getWorld().getBlockAt(target.getLocation()), block));
            return;
        }
        boolean on = action.equals("toggle") ? !isOn(target) : action.equals("on");
        setOn(target, on);
        if (sender != target) {
            send(sender, on ? "player-enabled" : "player-disabled", "player", target.getName());
        }
    }

    @Override
    protected List<String> complete(CommandSender sender, String[] args) {
        if (args.length == 1) {
            return List.of("on", "off", "toggle", "essai", "stats");
        }
        if (args.length == 2 && !args[0].equalsIgnoreCase("stats")) {
            return Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
        }
        if (!args[0].equalsIgnoreCase("essai")) {
            return List.of();
        }
        return args.length == 3 ? List.copyOf(moments.keySet()) : args.length == 4 ? blocks.keySet().stream().map(Material::name).toList() : List.of();
    }

    /** Résumé des compteurs depuis le démarrage du module. */
    private String stats() {
        long total = 0;
        StringBuilder text = new StringBuilder();
        for (String name : moments.keySet()) {
            long n = played.containsKey(name) ? played.get(name).sum() : 0;
            total += n;
            text.append(", ").append(n).append(' ').append(name);
        }
        return String.format(Locale.ROOT, "%d min%s, %d restées muettes (trop rapprochées), %.0f µs par réponse",
                (System.nanoTime() - startedAt) / 60_000_000_000L, text, silent.sum(), total == 0 ? 0 : nanos.sum() / 1000.0 / total);
    }
}
