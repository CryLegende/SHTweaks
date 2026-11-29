package org.Cry_Legende.sHTweaks.modules;

import com.bgsoftware.superiorskyblock.api.SuperiorSkyblockAPI;
import com.bgsoftware.superiorskyblock.api.island.Island;
import com.bgsoftware.superiorskyblock.api.island.SortingType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.TextReplacementConfig;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import org.Cry_Legende.sHTweaks.Module;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.math.BigInteger;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.LongAdder;

/**
 * Annonce au joueur les mouvements utiles de son île dans le classement (modules.islandrank).
 *
 * <p>La place est celle du scoreboard, %superior_island_top_level_position% : position de l'île dans la liste triée
 * LEVEL que SuperiorSkyblock2 tient à jour, plus un. Chaque joueur connecté est vérifié tous les interval-seconds,
 * comptés depuis sa connexion, ce qui répartit les vérifications. Sa place est comparée à la dernière qui lui a été
 * annoncée ({@link IslandRankRules}) ; sa première vérification note la place sans rien dire. Une annonce attend
 * cooldown-minutes depuis la précédente faite à ce joueur. Chaque membre d'une île est suivi pour lui-même.</p>
 *
 * <p>Place notée, île et heure de la dernière annonce sont gardées sur le joueur (données persistantes), elles
 * survivent aux redémarrages. Un joueur qui change d'île repart de la place de sa nouvelle île.</p>
 *
 * <p>Tout se passe dans une tâche du thread principal, une fois par seconde : le planificateur Bukkit passe avant la
 * phase où DivineMC fait tourner les mondes en parallèle, les données du joueur sont lues sans concurrence. La liste
 * triée de SuperiorSkyblock2 est lue sous son verrou de lecture (elle est triée sur un autre fil) ; une lecture
 * parcourt la liste jusqu'à l'île, quelques microsecondes pour quelques milliers d'îles.</p>
 */
public final class IslandRankModule extends Module {

    /** Tri du placeholder %superior_island_top_level_position% du scoreboard. */
    private static final String SORTING = "LEVEL";

    private NamespacedKey islandKey;
    private NamespacedKey placeKey;
    private NamespacedKey timeKey;
    private long intervalMillis;
    private long cooldownMillis;
    private IslandRankRules rules;
    private String clickCommand;
    private boolean log;
    private Sound sound;
    private float volume;
    private float pitch;
    private SortingType sorting;
    /** Heure (ms) de la prochaine vérification de chaque joueur connecté. */
    private final Map<UUID, Long> nextCheck = new ConcurrentHashMap<>();
    private BukkitTask task;

    // Coût mesuré, donné par /shtweaks islandrank stats et écrit dans la console à l'arrêt du module
    private long startedAt;
    private final LongAdder checks = new LongAdder();
    private final LongAdder checkNanos = new LongAdder();
    private final LongAdder climbs = new LongAdder();
    private final LongAdder tierAnnouncements = new LongAdder();
    private final LongAdder overtaken = new LongAdder();
    private final LongAdder waiting = new LongAdder();

    @Override
    protected void load(ConfigurationSection config) {
        islandKey = new NamespacedKey(plugin, "islandrank-island");
        placeKey = new NamespacedKey(plugin, "islandrank-place");
        timeKey = new NamespacedKey(plugin, "islandrank-time");
        intervalMillis = Math.max(1, config.getInt("interval-seconds", 300)) * 1000L;
        cooldownMillis = (long) (Math.max(0.0, config.getDouble("cooldown-minutes", 60)) * 60_000L);
        List<Integer> tiers = config.isList("tiers") ? config.getIntegerList("tiers")
                : List.of(1000, 500, 100, 50, 20, 10, 3, 1);
        rules = new IslandRankRules(config.getDouble("climb.percent", 25), config.getInt("climb.min-places", 5),
                tiers, config.getInt("every-place-top", 20), config.getInt("overtaken-top", 10));
        clickCommand = config.getString("click-command", "/is top").trim();
        log = config.getBoolean("log", false);
        String soundName = config.getString("sound.name", "BLOCK_NOTE_BLOCK_HARP");
        sound = Sounds.sound(soundName);
        if (sound == null && !Sounds.silent(soundName)) {
            plugin.getLogger().warning(path("sound.name") + " : son « " + soundName + " » inconnu, aucun son.");
        }
        volume = (float) Math.max(0.0, config.getDouble("sound.volume", 0.5));
        pitch = (float) Math.clamp(config.getDouble("sound.pitch", 1.2), 0.5, 2.0);
        sorting = SortingType.getByName(SORTING);
        if (sorting == null) {
            throw new IllegalStateException("tri " + SORTING + " inconnu de SuperiorSkyblock2");
        }
        // Rechargement : les joueurs déjà là sont répartis sur un intervalle, pas tous vérifiés au même tick
        long now = System.currentTimeMillis();
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            nextCheck.put(player.getUniqueId(), now + 1000L + ThreadLocalRandom.current().nextLong(intervalMillis));
        }
        startedAt = System.nanoTime();
        task = plugin.getServer().getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L);
    }

    @Override
    protected void unload() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        nextCheck.clear();
        if (checks.sum() > 0) {
            plugin.getLogger().info("islandrank : " + stats());
        }
    }

    /** Résumé des compteurs depuis le démarrage du module. */
    private String stats() {
        long n = checks.sum();
        return String.format(Locale.ROOT,
                "%d min, %d vérifications (%.1f µs chacune), %d montées, %d paliers, %d dépassées annoncées, "
                        + "%d en attente du délai",
                (System.nanoTime() - startedAt) / 60_000_000_000L,
                n, n == 0 ? 0.0 : checkNanos.sum() / 1000.0 / n,
                climbs.sum(), tierAnnouncements.sum(), overtaken.sum(), waiting.sum());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        nextCheck.put(event.getPlayer().getUniqueId(), System.currentTimeMillis() + intervalMillis);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        nextCheck.remove(event.getPlayer().getUniqueId());
    }

    /** Une fois par seconde : vérifie les joueurs dont l'heure est venue. */
    private void tick() {
        if (nextCheck.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<UUID, Long>> it = nextCheck.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Long> entry = it.next();
            if (entry.getValue() > now) {
                continue;
            }
            Player player = plugin.getServer().getPlayer(entry.getKey());
            if (player == null) {
                it.remove();
                continue;
            }
            entry.setValue(now + intervalMillis);
            long start = System.nanoTime();
            try {
                check(player, now);
            } catch (RuntimeException e) {
                plugin.getLogger().warning("islandrank : vérification de " + player.getName() + " impossible : " + e);
            }
            checkNanos.add(System.nanoTime() - start);
            checks.increment();
        }
    }

    private void check(Player player, long now) {
        Island island = SuperiorSkyblockAPI.getPlayer(player).getIsland();
        if (island == null) {
            return;
        }
        int place = SuperiorSkyblockAPI.getGrid().getIslandPosition(island, sorting) + 1;
        if (place < 1) {
            // île hors du classement (ignorée par un admin)
            return;
        }
        PersistentDataContainer data = player.getPersistentDataContainer();
        String islandId = island.getUniqueId().toString();
        Integer base = data.get(placeKey, PersistentDataType.INTEGER);
        if (base == null || !islandId.equals(data.get(islandKey, PersistentDataType.STRING))) {
            // Première vérification sur cette île : la place est notée, rien n'est dit
            data.set(islandKey, PersistentDataType.STRING, islandId);
            data.set(placeKey, PersistentDataType.INTEGER, place);
            if (log) {
                plugin.getLogger().info("islandrank : " + player.getName() + " place notée " + place);
            }
            return;
        }
        IslandRankRules.Decision decision = rules.decide(base, place);
        if (decision.kind() == IslandRankRules.Kind.REBASE) {
            data.set(placeKey, PersistentDataType.INTEGER, place);
            if (log) {
                plugin.getLogger().info("islandrank : " + player.getName() + " a reculé, place notée " + base + " -> " + place);
            }
            return;
        }
        if (!decision.announces()) {
            return;
        }
        Long last = data.get(timeKey, PersistentDataType.LONG);
        if (last != null) {
            long since = now - last;
            if (since >= 0 && since < cooldownMillis) {
                waiting.increment();
                return;
            }
        }
        Component message = message(decision, island, base, place);
        if (Component.empty().equals(message)) {
            return;
        }
        player.sendMessage(message);
        if (decision.kind() != IslandRankRules.Kind.OVERTAKEN && sound != null) {
            player.playSound(player, sound, SoundCategory.MASTER, volume, pitch);
        }
        data.set(placeKey, PersistentDataType.INTEGER, place);
        data.set(timeKey, PersistentDataType.LONG, now);
        switch (decision.kind()) {
            case CLIMB -> climbs.increment();
            case TIER -> tierAnnouncements.increment();
            default -> overtaken.increment();
        }
        if (log) {
            plugin.getLogger().info("islandrank : " + player.getName() + " " + decision.kind().name().toLowerCase(Locale.ROOT)
                    + (decision.kind() == IslandRankRules.Kind.TIER ? " " + decision.tier() : "")
                    + ", " + base + " -> " + place);
        }
    }

    /** Message à envoyer, cliquable ; vide s'il n'y a rien à dire (texte vide, île de devant introuvable). */
    private Component message(IslandRankRules.Decision decision, Island island, int base, int place) {
        String placeText = place == 1 ? text("place-first") : text("place", "n", number(place));
        Component message;
        switch (decision.kind()) {
            case TIER -> message = decision.tier() == 1
                    ? message("climb", "place", placeText, "gain", number(base - place))
                    : message("tier", "top", number(decision.tier()), "gain", number(base - place));
            case CLIMB -> message = message("climb", "place", placeText, "gain", number(base - place));
            default -> {
                // L'île juste devant : celle qui a pris la place quand le joueur n'en a perdu qu'une
                Island ahead = SuperiorSkyblockAPI.getGrid().getIsland(place - 2, sorting);
                if (ahead == null || ahead.equals(island)) {
                    return Component.empty();
                }
                BigInteger needed = IslandRankRules.levelsNeeded(ahead.getIslandLevel(), island.getIslandLevel());
                String levels = needed.equals(BigInteger.ONE) ? text("levels-one", "n", "1")
                        : text("levels-many", "n", number(needed));
                String name = ahead.getStrippedName().isEmpty() ? ahead.getOwner().getName() : ahead.getStrippedName();
                message = message("overtaken", "place", placeText, "levels", levels)
                        // Nom choisi par un joueur : glissé tel quel, jamais lu comme des codes couleur
                        .replaceText(TextReplacementConfig.builder().matchLiteral("{island}")
                                .replacement((TextComponent.Builder builder) -> builder.content(name)).build());
            }
        }
        if (Component.empty().equals(message)) {
            return message;
        }
        if (!clickCommand.isEmpty()) {
            message = message.clickEvent(ClickEvent.runCommand(clickCommand));
            Component hover = message("hover");
            if (!Component.empty().equals(hover)) {
                message = message.hoverEvent(HoverEvent.showText(hover));
            }
        }
        return message;
    }

    /** Nombre avec une espace entre les milliers, comme le reste du serveur (4 000). */
    private static String number(long value) {
        return String.format(Locale.ROOT, "%,d", value).replace(',', ' ');
    }

    private static String number(BigInteger value) {
        return String.format(Locale.ROOT, "%,d", value).replace(',', ' ');
    }

    @Override
    protected boolean hasCommand() {
        return true;
    }

    @Override
    protected void command(CommandSender sender, String[] args) {
        if (args.length == 1 && args[0].equalsIgnoreCase("stats")) {
            send(sender, "stats", "stats", stats());
            return;
        }
        send(sender, "usage");
    }

    @Override
    protected List<String> complete(CommandSender sender, String[] args) {
        return args.length == 1 ? List.of("stats") : List.of();
    }
}
