package org.Cry_Legende.sHTweaks.modules;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.Cry_Legende.sHTweaks.Module;
import org.Cry_Legende.sHTweaks.SHTweaks;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.event.HandlerList;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Les petites fonctions de base, qui ne méritent ni un plugin ni un module à elles seules : chacune est une classe
 * {@link EssentialsFeature}, avec sa section et son « enabled » dans modules/essentials.yml. Le module les crée dans
 * l'ordre de {@link #FEATURES}, ne démarre que celles qui sont allumées et dont les plugins sont là, et les arrête
 * toutes avec lui. Une fonction qui plante au démarrage est coupée seule : les autres tournent.
 */
public final class EssentialsModule extends Module {

    /** Une fonction connue : sa clé dans le fichier, qui la crée (seulement si elle tourne) et les plugins qu'il lui faut. */
    private record FeatureType(String name, Supplier<EssentialsFeature> factory, List<String> requires, String retired) {
        static FeatureType of(String name, Supplier<EssentialsFeature> factory, String... requires) {
            return new FeatureType(name, factory, List.of(requires), null);
        }

        /** Le plugin dont la fonction a pris la place : tant qu'il est installé, la fonction ne tourne pas. */
        FeatureType retires(String plugin) {
            return new FeatureType(name, factory, requires, plugin);
        }
    }

    // () -> new X() et non X::new : la classe d'une fonction n'est chargée que si elle tourne, jamais quand un plugin
    // qu'elle demande manque (ses classes en dépendent). L'ordre est celui du fichier : par thème.
    private static final List<FeatureType> FEATURES = List.of(
            // Régions et mondes
            FeatureType.of("zones", () -> new EssentialsZonesFeature()),
            FeatureType.of("tempblocks", () -> new EssentialsTempBlocks(), "WorldGuard").retires("SHTempBlocks"),
            FeatureType.of("loadingscreen", () -> new EssentialsLoadingScreen(), "packetevents").retires("SHLoadingScreen"),
            // Nouveautés du jeu bloquées
            FeatureType.of("gardefous", () -> new EssentialsGardeFous()).retires("SHGardeFous"),
            FeatureType.of("legacyitems", () -> new EssentialsLegacyItems()),
            // Objets, enclumes, améthyste, sculk, fours
            FeatureType.of("items", () -> new EssentialsItems()),
            FeatureType.of("anvils", () -> new EssentialsAnvils()),
            FeatureType.of("anvilcost", () -> new EssentialsAnvilCost()),
            FeatureType.of("bonemeal", () -> new EssentialsBonemeal()),
            FeatureType.of("amethyst", () -> new EssentialsAmethyst()),
            FeatureType.of("sculk", () -> new EssentialsSculk()),
            FeatureType.of("furnacexp", () -> new EssentialsFurnaceXp()),
            // Cultures
            FeatureType.of("crops", () -> new EssentialsCrops()),
            FeatureType.of("farmland", () -> new EssentialsFarmland()),
            // Animaux et mobs
            FeatureType.of("slimes", () -> new EssentialsSlimes()),
            FeatureType.of("eggs", () -> new EssentialsEggs()),
            FeatureType.of("pets", () -> new EssentialsPets()),
            FeatureType.of("spawnersafk", () -> new EssentialsSpawnersAfk(), "Essentials"),
            // Joueurs : pancartes, commandes, cadres, entités posées
            FeatureType.of("signedit", () -> new EssentialsSignEdit(), "SuperiorSkyblock2"),
            FeatureType.of("spamkick", () -> new EssentialsSpamKick()),
            FeatureType.of("entityplace", () -> new EssentialsEntityPlace(), "WorldGuard"),
            FeatureType.of("invisibleframes", () -> new EssentialsInvisibleFrames()));

    /** Noms des fonctions, dans l'ordre du fichier. */
    public static List<String> featureNames() {
        return FEATURES.stream().map(FeatureType::name).toList();
    }

    // Lu aussi depuis les commandes et le complément de commande, qui peuvent venir d'un autre fil
    private final Map<String, EssentialsFeature> active = Collections.synchronizedMap(new LinkedHashMap<>());
    // Pourquoi une fonction ne tourne pas : « off », « missing <plugin> » ou « failed »
    private final Map<String, String> stopped = new ConcurrentHashMap<>();
    private final List<ScheduledTask> tasks = new ArrayList<>();

    SHTweaks plugin() {
        return plugin;
    }

    /** Une tâche prise par une fonction : arrêtée avec elle, que le module redémarre ou s'arrête. */
    void track(ScheduledTask task) {
        synchronized (tasks) {
            tasks.add(task);
        }
    }

    @Override
    protected void load(ConfigurationSection config) {
        stopped.clear();
        for (FeatureType type : FEATURES) {
            ConfigurationSection section = config.getConfigurationSection(type.name());
            if (section == null || !section.getBoolean("enabled")) {
                stopped.put(type.name(), "off");
                continue;
            }
            if (type.retired() != null && plugin.getServer().getPluginManager().getPlugin(type.retired()) != null) {
                plugin.getLogger().warning("essentials : fonction " + type.name() + " coupée, " + type.retired()
                        + " est encore installé (ses fichiers seront repris au premier démarrage sans lui).");
                stopped.put(type.name(), "retired " + type.retired());
                continue;
            }
            String missing = type.requires().stream()
                    .filter(name -> !plugin.getServer().getPluginManager().isPluginEnabled(name)).findFirst().orElse(null);
            if (missing != null) {
                plugin.getLogger().warning("essentials : fonction " + type.name() + " coupée, " + missing + " absent.");
                stopped.put(type.name(), "missing " + missing);
                continue;
            }
            EssentialsFeature feature = null;
            try {
                feature = type.factory().get();
                feature.start(this, type.name(), section);
                plugin.getServer().getPluginManager().registerEvents(feature, plugin);
                active.put(type.name(), feature);
            } catch (RuntimeException | LinkageError e) {
                plugin.getLogger().severe("essentials : fonction " + type.name() + " coupée, erreur au démarrage : " + e);
                if (feature != null) {
                    stopFeature(feature);
                }
                stopped.put(type.name(), "failed");
            }
        }
        plugin.getLogger().info("essentials : " + active.size() + "/" + FEATURES.size() + " fonction(s) active(s) : "
                + String.join(", ", active.keySet()));
    }

    @Override
    protected void unload() {
        List<EssentialsFeature> running = new ArrayList<>(active.values());
        active.clear();
        Collections.reverse(running);
        running.forEach(this::stopFeature);
        synchronized (tasks) {
            tasks.forEach(ScheduledTask::cancel);
            tasks.clear();
        }
    }

    private void stopFeature(EssentialsFeature feature) {
        HandlerList.unregisterAll(feature);
        try {
            feature.stop();
        } catch (RuntimeException e) {
            plugin.getLogger().warning("essentials : arrêt de la fonction " + feature.name() + " : " + e);
        }
    }

    // ------------------------------------------------------------------------------------------------ commandes

    @Override
    protected List<String> subcommands() {
        List<String> subs = new ArrayList<>(List.of(id()));
        synchronized (active) {
            for (EssentialsFeature feature : active.values()) {
                subs.addAll(feature.subcommands());
            }
        }
        return subs;
    }

    @Override
    protected void command(String sub, CommandSender sender, String[] args) {
        if (!sub.equals(id())) {
            EssentialsFeature owner = owner(sub);
            if (owner != null) {
                owner.command(sub, sender, args);
            }
            return;
        }
        String action = args.length == 1 ? args[0].toLowerCase(Locale.ROOT) : "";
        switch (action) {
            case "stats" -> {
                EssentialsFeature zones = active.get("zones");
                if (zones instanceof EssentialsZonesFeature z) {
                    z.stats(sender);
                } else {
                    send(sender, "zones-off");
                }
            }
            case "loadingscreen" -> {
                EssentialsFeature screen = active.get("loadingscreen");
                if (screen instanceof EssentialsLoadingScreen s) {
                    s.status(sender);
                } else {
                    send(sender, "loadingscreen-off");
                }
            }
            case "functions" -> functions(sender);
            default -> send(sender, "usage");
        }
    }

    /** Une ligne par fonction : allumée, coupée dans son fichier, plugin absent ou plantée au démarrage. */
    private void functions(CommandSender sender) {
        send(sender, "functions-header");
        for (FeatureType type : FEATURES) {
            if (active.containsKey(type.name())) {
                send(sender, "function-on", "function", type.name());
                continue;
            }
            String why = stopped.getOrDefault(type.name(), "off");
            if (why.startsWith("retired ")) {
                send(sender, "function-retired", "function", type.name(), "plugin", why.substring("retired ".length()));
            } else if (why.startsWith("missing ")) {
                send(sender, "function-missing", "function", type.name(), "plugin", why.substring("missing ".length()));
            } else if (why.equals("failed")) {
                send(sender, "function-failed", "function", type.name());
            } else {
                send(sender, "function-off", "function", type.name());
            }
        }
    }

    @Override
    protected List<String> complete(String sub, CommandSender sender, String[] args) {
        if (!sub.equals(id())) {
            EssentialsFeature owner = owner(sub);
            return owner == null ? List.of() : owner.complete(sub, sender, args);
        }
        return args.length == 1 ? List.of("stats", "loadingscreen", "functions") : List.of();
    }

    private EssentialsFeature owner(String sub) {
        synchronized (active) {
            for (EssentialsFeature feature : active.values()) {
                if (feature.subcommands().contains(sub)) {
                    return feature;
                }
            }
        }
        return null;
    }
}
