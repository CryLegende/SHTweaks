package org.Cry_Legende.sHTweaks.modules;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.TextColor;
import org.Cry_Legende.sHTweaks.Module;
import org.Cry_Legende.sHTweaks.SHTweaks;
import org.Cry_Legende.sHTweaks.modules.RedstoneBlocks.ChunkRef;
import org.Cry_Legende.sHTweaks.modules.SlowedBlocks.Slowed;
import org.Cry_Legende.socle.ViaSupport;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockRedstoneEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.PluginManager;

import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Predicate;

/**
 * Freine la redstone trop rapide (horloges, machines à lag). Pendant une période, chaque bloc peut s'allumer un nombre
 * de fois réglé et chaque chunk laisser passer un total réglé ; au-delà, l'allumage est refusé jusqu'à la période
 * suivante et le bloc fume. Un bloc refusé que le jeu laisserait bloqué (répéteur alimenté qui reste éteint, horloge
 * qui perd son impulsion) est relancé au début de la période suivante, avec la relance du module redstone : l'horloge
 * repart, plus lentement. Les blocs d'un chunk qui se décharge avant sont gardés dans ses données et relancés quand
 * il tourne de nouveau ; sur une île sans membre connecté, SuperiorSkyblock2 refuse la relance et le module redstone
 * la reprend quand l'île redevient active.
 * <p>
 * Les allumages arrivent de plusieurs fils à la fois (mondes et régions) : compteurs et listes sont concurrents, et
 * le changement de période se fait entre deux ticks, sur le fil principal.
 * <p>
 * L'avertissement d'un membre de l'île se clique : les blocs freinés autour de lui sont entourés, pour lui seul
 * ({@link RedstoneOutlines}). Ils sont pris dans la période en cours et dans celle d'avant, gardée seulement quand un bloc
 * y a été refusé ; rien d'autre n'est retenu ni calculé tant que personne ne clique.
 */
public final class RedstoneLimitModule extends Module {

    /** Allumages comptés et blocs refusés d'une période ; la suivante repart d'une instance neuve. */
    private static final class Period {
        final RedstoneLimits limits = new RedstoneLimits();
        final Map<ChunkRef, Set<Integer>> refused = new ConcurrentHashMap<>();
    }

    private volatile Period period = new Period();
    /** La période qui vient de finir, si un bloc y a été refusé ; null sinon. */
    private volatile Period previous;

    private NamespacedKey key;
    private long periodTicks;
    private int perBlock;
    private Map<Material, Integer> perType;
    private int perChunk;
    private int maxPush;
    private Set<String> worlds;
    private boolean replay;
    private int replayMaxPerChunk;
    private int replayMaxPerPeriod;
    private Particle particle;
    private int particleCount;
    private Sound sound;
    private float volume;
    private float pitch;
    private double notifyRadius;
    private long notifyCooldownMillis;

    /** Dernier avertissement envoyé à chaque joueur, en millisecondes. */
    private final Map<UUID, Long> notified = new ConcurrentHashMap<>();

    /** Un clic par seconde au plus : les suivants sont ignorés. */
    private static final long SHOW_PAUSE_MILLIS = 1000;
    /** Premier client qui sait renvoyer un clic au serveur sans passer par une commande (1.21.6). */
    private static final int CLICK_PROTOCOL = 771;
    private static final String ADMIN = "shtweaks.admin.redstonelimit";

    /** Contours envoyés en paquets ; null sans PacketEvents ou avec show.enabled: false, l'avertissement ne se clique pas. */
    private RedstoneOutlines outlines;
    /** Îles de SuperiorSkyblock2 ; null sans lui, seul le staff voit alors les blocs freinés. */
    private RedstoneIslands islands;
    private boolean via;
    private int showRadius;
    private int showMax;
    private int showSeconds;
    private int showColor;
    private BlockData showFrame;
    /** Le clic de l'avertissement : le même pour tous, valable tant que le serveur tourne. */
    private ClickEvent<?> click;
    /** Dernier clic de chaque joueur, en millisecondes. */
    private final Map<UUID, Long> clicked = new ConcurrentHashMap<>();

    private final LongAdder counted = new LongAdder();
    private final LongAdder samples = new LongAdder();
    private final LongAdder sampleNanos = new LongAdder();
    private final LongAdder refusals = new LongAdder();
    private final LongAdder replays = new LongAdder();
    private final LongAdder replayRounds = new LongAdder();
    private final LongAdder replayNanos = new LongAdder();
    private final LongAdder pistons = new LongAdder();
    private final LongAdder shows = new LongAdder();
    private final LongAdder showNanos = new LongAdder();
    private long startedAt;

    @Override
    protected void load(ConfigurationSection config) {
        key = new NamespacedKey(plugin, "redstonelimit_pending");
        periodTicks = Math.max(1, config.getLong("period-ticks", 60));
        perBlock = config.getInt("per-block", 2);
        perType = new EnumMap<>(Material.class);
        ConfigurationSection types = config.getConfigurationSection("per-block-types");
        if (types != null) {
            for (String name : types.getKeys(false)) {
                Material material = org.Cry_Legende.socle.NomsJeu.materiau(name, null, null);
                if (material == null || !material.isBlock()) {
                    warn("per-block-types", "bloc inconnu « " + name + " », ignoré.");
                } else {
                    perType.put(material, types.getInt(name));
                }
            }
        }
        perChunk = config.getInt("per-chunk", 1024);
        maxPush = config.getInt("max-piston-push", 12);
        worlds = Set.copyOf(config.getStringList("worlds"));
        replay = config.getBoolean("replay", true);
        replayMaxPerChunk = Math.max(1, config.getInt("replay-max-per-chunk", 256));
        replayMaxPerPeriod = Math.max(1, config.getInt("replay-max-per-period", 1000));

        String particleName = config.getString("smoke.particle", "SMOKE");
        particle = null;
        if (!Sounds.silent(particleName)) {
            try {
                particle = Sounds.particle(particleName);
            } catch (IllegalArgumentException e) {
                particle = null;
            }
            if (particle == null || particle.getDataType() != Void.class) {
                plugin.getLogger().warning(path("smoke.particle") + " : « " + particleName
                        + " » n'est pas une particule sans données, SMOKE utilisée.");
                particle = Particle.SMOKE;
            }
        }
        particleCount = Math.max(1, config.getInt("smoke.count", 6));

        String soundName = config.getString("sound.name", "");
        sound = Sounds.sound(soundName);
        if (sound == null && !Sounds.silent(soundName)) {
            warn("sound.name", "son inconnu « " + soundName + " », aucun son.");
        }
        volume = (float) config.getDouble("sound.volume", 0.4);
        pitch = (float) Math.clamp(config.getDouble("sound.pitch", 1.0), 0.5, 2.0);

        notifyRadius = Math.max(0, config.getDouble("notify.radius", 16));
        notifyCooldownMillis = Math.max(0, config.getLong("notify.cooldown-seconds", 300)) * 1000L;

        loadShow(config);

        period = new Period();
        // Rechargement : reprend les blocs gardés dans les chunks déjà chargés
        if (replay) {
            for (World world : plugin.getServer().getWorlds()) {
                if (inWorlds(world)) {
                    for (Chunk chunk : world.getLoadedChunks()) {
                        readChunk(chunk);
                    }
                }
            }
        }
        startedAt = System.nanoTime();
        repeat(this::nextPeriod, periodTicks, periodTicks);
    }

    /** Section show : les blocs freinés entourés au clic sur l'avertissement. */
    private void loadShow(ConfigurationSection config) {
        showRadius = Math.clamp(config.getInt("show.radius", 64), 1, 256);
        showMax = Math.clamp(config.getInt("show.max-blocks", 200), 1, 1000);
        showSeconds = Math.clamp(config.getInt("show.seconds", 15), 1, 300);
        TextColor color = TextColor.fromHexString(config.getString("show.color", "#FF3030").trim());
        if (color == null) {
            warn("show.color", "« " + config.getString("show.color") + " » n'est pas une couleur #RRGGBB, rouge utilisé.");
            color = TextColor.color(0xFF3030);
        }
        showColor = color.value();
        Material frame = org.Cry_Legende.socle.NomsJeu.materiau(config.getString("show.frame", "RED_STAINED_GLASS"), null, null);
        if (frame == null || !frame.isBlock() || frame.isAir()) {
            warn("show.frame", "bloc inconnu « " + config.getString("show.frame") + " », RED_STAINED_GLASS utilisé.");
            frame = Material.RED_STAINED_GLASS;
        }
        showFrame = frame.createBlockData();
        PluginManager plugins = plugin.getServer().getPluginManager();
        islands = plugins.isPluginEnabled("SuperiorSkyblock2") ? new RedstoneIslands() : null;
        via = plugins.isPluginEnabled("ViaVersion");
        outlines = config.getBoolean("show.enabled", true) && plugins.isPluginEnabled("packetevents")
                ? new RedstoneOutlines(plugin) : null;
        // Par le plugin et non par cette instance : un avertissement encore dans le chat se clique après un rechargement
        SHTweaks tweaks = plugin;
        String module = id();
        click = outlines == null ? null : ClickEvent.callback(audience -> {
            if (audience instanceof Player player && tweaks.isEnabled()) {
                tweaks.getServer().getScheduler().runTask(tweaks, () -> {
                    if (tweaks.activeModule(module) instanceof RedstoneLimitModule active) {
                        active.show(player);
                    }
                });
            }
        }, options -> options.uses(ClickCallback.UNLIMITED_USES).lifetime(Duration.ofDays(2)));
    }

    @Override
    protected void unload() {
        // Les blocs refusés de la période en cours sont gardés dans leur chunk : relancés au prochain démarrage
        Period last = period;
        period = new Period();
        previous = null;
        if (outlines != null) {
            outlines.clear();
        }
        clicked.clear();
        if (replay) {
            for (Map.Entry<ChunkRef, Set<Integer>> entry : last.refused.entrySet()) {
                ChunkRef ref = entry.getKey();
                World world = plugin.getServer().getWorld(ref.world());
                if (world != null && world.isChunkLoaded(ref.x(), ref.z())) {
                    writeChunk(world.getChunkAt(ref.x(), ref.z()), entry.getValue());
                }
            }
        }
        notified.clear();
        if (counted.sum() > 0) {
            plugin.getLogger().info("redstonelimit : " + stats());
        }
    }

    private boolean inWorlds(World world) {
        return worlds.isEmpty() || worlds.contains(world.getName());
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onRedstone(BlockRedstoneEvent event) {
        // Seuls les allumages (courant qui part de zéro) sont comptés
        if (event.getOldCurrent() != 0 || event.getNewCurrent() <= 0) {
            return;
        }
        Block block = event.getBlock();
        World world = block.getWorld();
        if (!inWorlds(world)) {
            return;
        }
        counted.increment();
        // Coût mesuré sur un allumage sur 64, pour ne pas le payer à chacun
        boolean sample = ThreadLocalRandom.current().nextInt(64) == 0;
        long started = sample ? System.nanoTime() : 0L;
        int limit = perType.isEmpty() ? perBlock : perType.getOrDefault(block.getType(), perBlock);
        Period current = period;
        int verdict = current.limits.allow(world.getUID(), block.getX(), block.getY(), block.getZ(), limit, perChunk);
        if (verdict != RedstoneLimits.ALLOWED) {
            event.setNewCurrent(0);
            refuse(current, block, verdict == RedstoneLimits.CHUNK ? perChunk : limit, verdict);
        }
        if (sample) {
            sampleNanos.add(System.nanoTime() - started);
            samples.increment();
        }
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        if (maxPush < 0 || event.getBlocks().size() <= maxPush) {
            return;
        }
        Block piston = event.getBlock();
        if (!inWorlds(piston.getWorld())) {
            return;
        }
        event.setCancelled(true);
        pistons.increment();
        smoke(piston);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChunkLoad(ChunkLoadEvent event) {
        if (replay && !event.isNewChunk() && inWorlds(event.getWorld())) {
            readChunk(event.getChunk());
        }
    }

    /** Un chunk qui se décharge garde ses blocs refusés dans ses données, relancés quand il tournera de nouveau. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onChunkUnload(ChunkUnloadEvent event) {
        if (!replay || !inWorlds(event.getWorld())) {
            return;
        }
        Period current = period;
        Set<Integer> blocks = current.refused.isEmpty() ? null : current.refused.remove(ChunkRef.of(event.getChunk()));
        writeChunk(event.getChunk(), blocks);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        notified.remove(event.getPlayer().getUniqueId());
        clicked.remove(event.getPlayer().getUniqueId());
    }

    /** Blocs gardés dans le chunk : à relancer à la fin de la période en cours. */
    private void readChunk(Chunk chunk) {
        int[] stored = chunk.getPersistentDataContainer().get(key, PersistentDataType.INTEGER_ARRAY);
        if (stored == null || stored.length == 0) {
            return;
        }
        Set<Integer> blocks = period.refused.computeIfAbsent(ChunkRef.of(chunk), ref -> ConcurrentHashMap.newKeySet());
        for (int packed : stored) {
            blocks.add(packed);
        }
    }

    private void writeChunk(Chunk chunk, Set<Integer> blocks) {
        PersistentDataContainer data = chunk.getPersistentDataContainer();
        if (blocks == null || blocks.isEmpty()) {
            if (data.has(key)) {
                data.remove(key);
            }
            return;
        }
        data.set(key, PersistentDataType.INTEGER_ARRAY, blocks.stream().mapToInt(Integer::intValue).toArray());
    }

    /** Note le bloc refusé : fumée la première fois de la période, avertissement au premier refus du chunk. */
    private void refuse(Period current, Block block, int limit, int verdict) {
        refusals.increment();
        ChunkRef ref = ChunkRef.of(block);
        Set<Integer> blocks = current.refused.get(ref);
        if (blocks == null) {
            Set<Integer> created = ConcurrentHashMap.newKeySet();
            blocks = current.refused.putIfAbsent(ref, created);
            if (blocks == null) {
                blocks = created;
                warnNearby(block, limit, verdict);
            }
        }
        if (blocks.size() < replayMaxPerChunk && blocks.add(RedstoneBlocks.pack(block))) {
            smoke(block);
        }
    }

    private void smoke(Block block) {
        World world = block.getWorld();
        if (particle != null) {
            world.spawnParticle(particle, block.getX() + 0.5, block.getY() + 0.6, block.getZ() + 0.5, particleCount,
                    0.2, 0.15, 0.2, 0.01);
        }
        if (sound != null) {
            world.playSound(new Location(world, block.getX() + 0.5, block.getY() + 0.5, block.getZ() + 0.5), sound,
                    SoundCategory.BLOCKS, volume, pitch);
        }
    }

    /**
     * redstonelimit.slowed (bloc trop rapide) ou slowed-chunk (chunk saturé) aux joueurs proches, au plus une fois par
     * délai pour chacun. {max} : allumages permis par période au bloc ou au chunk refusé.
     */
    private void warnNearby(Block block, int limit, int verdict) {
        String messageKey = verdict == RedstoneLimits.CHUNK ? "slowed-chunk" : "slowed";
        if (notifyRadius <= 0 || text(messageKey).isEmpty()) {
            return;
        }
        String seconds = periodTicks % 20 == 0 ? String.valueOf(periodTicks / 20)
                : String.format(Locale.ROOT, "%.1f", periodTicks / 20.0);
        Component text = message(messageKey, "max", String.valueOf(limit + 1), "seconds", seconds);
        double radiusSquared = notifyRadius * notifyRadius;
        long now = System.currentTimeMillis();
        Location at = new Location(block.getWorld(), block.getX() + 0.5, block.getY() + 0.5, block.getZ() + 0.5);
        Location where = new Location(null, 0, 0, 0);
        for (Player player : block.getWorld().getPlayers()) {
            if (player.getLocation(where).distanceSquared(at) > radiusSquared) {
                continue;
            }
            Long last = notified.get(player.getUniqueId());
            if (last != null && now - last < notifyCooldownMillis) {
                continue;
            }
            notified.put(player.getUniqueId(), now);
            player.sendMessage(clickable(player, at) ? withClick(player, text) : text);
        }
    }

    /** Vrai si ce joueur peut faire entourer les blocs freinés de cet endroit : membre de l'île, ou staff. */
    private boolean clickable(Player player, Location at) {
        return outlines != null && !text("show-button").isEmpty()
                && (player.hasPermission(ADMIN) || (islands != null && islands.member(player, at)));
    }

    /** L'avertissement suivi de son bouton : toute la ligne se clique. */
    private Component withClick(Player player, Component text) {
        // Un client d'avant 1.21.6 ne connaît que le clic qui lance une commande
        int protocol = via ? ViaSupport.protocol(player) : 0;
        Component line = text.append(message("show-button")).clickEvent(protocol > 0 && protocol < CLICK_PROTOCOL
                ? ClickEvent.runCommand("/shtweaks " + id() + " show") : click);
        Component hover = message("show-hover");
        return hover.equals(Component.empty()) ? line : line.hoverEvent(HoverEvent.showText(hover));
    }

    /**
     * Fil principal : entoure pour ce joueur les blocs freinés autour de lui, les plus actifs d'abord, et lui dit où sont
     * les autres. Seuls ceux de l'île où il se tient comptent.
     */
    private void show(Player player) {
        long now = System.currentTimeMillis();
        Long last = clicked.put(player.getUniqueId(), now);
        if (!player.isOnline() || outlines == null || (last != null && now - last < SHOW_PAUSE_MILLIS)) {
            return;
        }
        Location at = player.getLocation();
        if (!player.hasPermission(ADMIN) && (islands == null || !islands.member(player, at))) {
            send(player, "show-elsewhere");
            return;
        }
        long started = System.nanoTime();
        World world = player.getWorld();
        SlowedBlocks slowed = SlowedBlocks.sort(slowed(world, at, islands == null ? null : islands.chunks(at)), showRadius, showMax);
        List<Block> blocks = new ArrayList<>(slowed.near().size());
        for (Slowed block : slowed.near()) {
            blocks.add(world.getBlockAt(block.x(), block.y(), block.z()));
        }
        outlines.show(player, blocks, showFrame, showColor, showSeconds);
        shows.increment();
        showNanos.add(System.nanoTime() - started);
        int count = blocks.size();
        if (count == 0) {
            send(player, slowed.rest() == 0 ? "shown-none" : "shown-far", "radius", String.valueOf(showRadius));
        } else {
            send(player, count == 1 ? "shown-one" : "shown", "count", String.valueOf(count), "seconds", String.valueOf(showSeconds));
        }
        Slowed nearest = slowed.nearest();
        if (nearest != null) {
            send(player, slowed.rest() == 1 ? "shown-rest-one" : "shown-rest", "rest", String.valueOf(slowed.rest()),
                    "distance", String.valueOf(Math.round(nearest.distance())), "x", String.valueOf(nearest.x()),
                    "y", String.valueOf(nearest.y()), "z", String.valueOf(nearest.z()));
        }
    }

    /**
     * Les blocs refusés de la période en cours et de celle d'avant dans ce monde.
     *
     * @param here chunks à regarder, null : tous
     */
    private List<Slowed> slowed(World world, Location at, Predicate<ChunkRef> here) {
        Period current = period;
        Period ended = previous;
        Map<ChunkRef, Set<Integer>> blocks = new HashMap<>();
        for (Period one : ended == null ? List.of(current) : List.of(current, ended)) {
            for (Map.Entry<ChunkRef, Set<Integer>> entry : one.refused.entrySet()) {
                ChunkRef ref = entry.getKey();
                if (ref.world().equals(world.getUID()) && (here == null || here.test(ref))) {
                    blocks.computeIfAbsent(ref, r -> new HashSet<>()).addAll(entry.getValue());
                }
            }
        }
        List<Slowed> found = new ArrayList<>();
        blocks.forEach((ref, packed) -> {
            for (int one : packed) {
                Block block = RedstoneBlocks.unpack(world, ref, one);
                int x = block.getX();
                int y = block.getY();
                int z = block.getZ();
                double dx = x + 0.5 - at.getX();
                double dy = y + 0.5 - at.getY();
                double dz = z + 0.5 - at.getZ();
                int tries = current.limits.tries(world.getUID(), x, y, z)
                        + (ended == null ? 0 : ended.limits.tries(world.getUID(), x, y, z));
                found.add(new Slowed(x, y, z, tries, Math.sqrt(dx * dx + dy * dy + dz * dz)));
            }
        });
        return found;
    }

    /**
     * Début d'une période : compteurs remis à zéro, puis relance des blocs refusés pendant celle qui finit. Au-delà de
     * replay-max-per-period relances, ou dans un chunk qui ne tourne pas encore, les blocs attendent la suivante.
     */
    private void nextPeriod() {
        Period ended = period;
        Period next = new Period();
        period = next;
        previous = outlines == null || ended.refused.isEmpty() ? null : ended;
        if (!replay || ended.refused.isEmpty()) {
            return;
        }
        long started = System.nanoTime();
        int budget = replayMaxPerPeriod;
        for (Map.Entry<ChunkRef, Set<Integer>> entry : ended.refused.entrySet()) {
            ChunkRef ref = entry.getKey();
            World world = plugin.getServer().getWorld(ref.world());
            if (world == null || !world.isChunkLoaded(ref.x(), ref.z())) {
                continue;
            }
            Chunk chunk = world.getChunkAt(ref.x(), ref.z());
            Chunk.LoadLevel level = chunk.getLoadLevel();
            if (budget <= 0 || (level != Chunk.LoadLevel.TICKING && level != Chunk.LoadLevel.ENTITY_TICKING)) {
                next.refused.computeIfAbsent(ref, r -> ConcurrentHashMap.newKeySet()).addAll(entry.getValue());
                continue;
            }
            int done = 0;
            for (Integer packed : entry.getValue()) {
                if (RedstoneBlocks.replay(RedstoneBlocks.unpack(world, ref, packed))) {
                    done++;
                }
            }
            budget -= entry.getValue().size();
            replays.add(done);
        }
        replayRounds.increment();
        replayNanos.add(System.nanoTime() - started);
    }

    /** Résumé des compteurs depuis le démarrage du module. */
    private String stats() {
        long n = samples.sum();
        long rounds = replayRounds.sum();
        return String.format(Locale.ROOT,
                "%d min, %d allumages comptés (%.2f µs chacun), %d refusés, %d blocs relancés (%.2f ms par relance), "
                        + "%d poussées de piston refusées, blocs freinés montrés %d fois (%.0f µs chacune)",
                (System.nanoTime() - startedAt) / 60_000_000_000L,
                counted.sum(), n == 0 ? 0.0 : sampleNanos.sum() / 1000.0 / n,
                refusals.sum(), replays.sum(), rounds == 0 ? 0.0 : replayNanos.sum() / 1_000_000.0 / rounds,
                pistons.sum(), shows.sum(), shows.sum() == 0 ? 0.0 : showNanos.sum() / 1000.0 / shows.sum());
    }

    @Override
    protected boolean hasCommand() {
        return true;
    }

    /** /shtweaks redstonelimit show : le clic d'un client ancien. Ouverte à tous, {@link #show} vérifie le droit du joueur. */
    @Override
    protected boolean open(String sub, String[] args) {
        return args.length == 1 && args[0].equalsIgnoreCase("show") && outlines != null;
    }

    @Override
    protected void command(CommandSender sender, String[] args) {
        if (args.length == 1 && args[0].equalsIgnoreCase("stats")) {
            send(sender, "stats", "stats", stats());
        } else if (args.length == 1 && args[0].equalsIgnoreCase("show") && sender instanceof Player player) {
            // La commande peut venir du fil d'un monde
            plugin.getServer().getScheduler().runTask(plugin, () -> show(player));
        } else {
            send(sender, "usage");
        }
    }

    @Override
    protected List<String> complete(CommandSender sender, String[] args) {
        return args.length == 1 ? List.of("stats", "show") : List.of();
    }
}
