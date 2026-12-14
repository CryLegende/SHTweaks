package org.Cry_Legende.sHTweaks.modules;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.Cry_Legende.sHTweaks.Module;
import org.Cry_Legende.sHTweaks.modules.ElevageGroups.Snap;
import org.bukkit.Chunk;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Animals;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Tameable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityBreedEvent;
import org.bukkit.event.entity.EntityEnterLoveModeEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;

/**
 * Élevage : trop d'animaux (ou de villageois) au même endroit, et le serveur ralentit. Tous les « cycle-ticks », les
 * animaux proches sont regroupés ; selon la taille du groupe, ils perdent leurs déplacements au hasard et leurs
 * collisions, ne se reproduisent plus, ou le surplus est tué.
 * <p>
 * Fils de région : chaque chunk est lu par le fil qui le possède (ordonnanceur de région), jamais l'entité d'une autre
 * région. Le regroupement se fait ensuite hors de tout fil de jeu, sur des clichés ; chaque action est rejouée sur le
 * fil de l'animal (ordonnanceur d'entité). Rien n'est lu ni écrit sur le fil d'une autre région.
 * <p>
 * Ce qui est posé sur un animal est noté dans ses données persistantes (bits {@link #REMOVE_MOVE}, {@link #NO_COLLIDE},
 * {@link #NO_BREED}) : un groupe qui se défait rend à ses animaux ce qui leur a été retiré. Les marques de l'ancien
 * plugin FarmControl sont reconnues et remplacées par celles du module.
 */
public final class ElevageModule extends Module {

    static final int REMOVE_MOVE = 1;
    static final int NO_COLLIDE = 2;
    static final int NO_BREED = 4;

    private static final String GOAL_PACKAGE = "net.minecraft.world.entity.ai.goal.";
    private static final long MESSAGE_GAP_MS = 500;
    private static final long CYCLE_TIMEOUT_MS = 5 * 60_000L;

    /**
     * Objectifs retirés (déplacements au hasard) des animaux de cette session. Statique : un /shtweaks reload ne doit
     * pas faire perdre ce qu'il faut rendre. Les clés sont faibles, un animal déchargé s'en va avec son entrée.
     */
    private static final Map<Mob, List<Object[]>> REMOVED_GOALS = Collections.synchronizedMap(new WeakHashMap<>());

    private record Profile(String name, Set<EntityType> types, boolean animals, int count, int distance, boolean sameChunk,
            boolean pure, int actions, boolean kill) {
        boolean matches(Mob mob) {
            return (animals && mob instanceof Animals) || types.contains(mob.getType());
        }
    }

    private record Exclusions(boolean tamed, boolean named, boolean loveMode, boolean leashed, boolean mounted,
            Set<EntityType> types, List<String> metadata, int youngerThan) {
    }

    private record Settings(int cycleTicks, int spreadTicks, Map<String, List<Profile>> perWorld, List<Profile> all,
            Exclusions exclusions, List<String> goalNames) {
    }

    /** Un cycle en cours : les clichés arrivent de plusieurs fils. */
    private static final class Cycle {
        final Map<String, List<Snap>> byWorld = new ConcurrentHashMap<>();
        final Set<UUID> seen = ConcurrentHashMap.newKeySet();
        final AtomicInteger pending = new AtomicInteger(1);
        final LongAdder regionNanos = new LongAdder();
        final long startedNanos = System.nanoTime();
        final long startedMs = System.currentTimeMillis();
    }

    private volatile Settings settings;
    private ScheduledTask task;
    private volatile Cycle running;

    private NamespacedKey markKey;
    private NamespacedKey legacyData;
    private NamespacedKey legacyBreeding;
    private final Map<UUID, Long> lastMessage = new ConcurrentHashMap<>();

    // Accès aux objectifs de déplacement du serveur : absent, l'action « remove-random-movement » est ignorée
    private Method getHandle;
    private Field goalSelectorField;
    private Method availableGoals;
    private Method addGoal;
    private Method removeGoal;
    private Method wrappedGoal;
    private Method wrappedPriority;
    private List<Class<?>> goalClasses = List.of();

    // Mesures depuis le démarrage du module
    private final LongAdder cycles = new LongAdder();
    private final LongAdder scanned = new LongAdder();
    private final LongAdder grouped = new LongAdder();
    private final LongAdder killed = new LongAdder();
    private final LongAdder applied = new LongAdder();
    private final LongAdder goalsRemoved = new LongAdder();
    private final LongAdder regionNanosTotal = new LongAdder();
    private final LongAdder analysisNanosTotal = new LongAdder();
    private volatile long lastWallMs;
    private volatile long lastRegionMs;
    private volatile long lastAnalysisMs;
    private volatile int lastScanned;
    private volatile int lastChunks;
    private volatile int lastKilled;
    private volatile int lastApplied;

    @Override
    protected void load(ConfigurationSection config) {
        markKey = new NamespacedKey(plugin, "elevage");
        legacyData = NamespacedKey.fromString("farmcontrol:data");
        legacyBreeding = NamespacedKey.fromString("farmcontrol:breeding-disabled");
        settings = read(config);
        openGoals(settings.goalNames());
        if (settings.all().isEmpty()) {
            plugin.getLogger().warning("Module elevage : aucun profil appliqué, rien ne sera surveillé.");
            return;
        }
        long period = settings.cycleTicks();
        task = plugin.getServer().getGlobalRegionScheduler().runAtFixedRate(plugin, t -> cycle(), period, period);
    }

    @Override
    protected void unload() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        running = null;
        lastMessage.clear();
    }

    // ---------------------------------------------------------------- configuration

    private Settings read(ConfigurationSection config) {
        Map<String, Profile> defined = new HashMap<>();
        ConfigurationSection profiles = config.getConfigurationSection("profiles");
        if (profiles != null) {
            for (String name : profiles.getKeys(false)) {
                ConfigurationSection section = profiles.getConfigurationSection(name);
                Profile profile = section == null ? null : profile(name, section);
                if (profile != null) {
                    defined.put(name.toLowerCase(Locale.ROOT), profile);
                }
            }
        }
        Map<String, List<Profile>> perWorld = new HashMap<>();
        Set<Profile> all = new HashSet<>();
        ConfigurationSection worlds = config.getConfigurationSection("worlds");
        if (worlds != null) {
            for (String world : worlds.getKeys(false)) {
                List<Profile> list = new ArrayList<>();
                for (String name : worlds.getStringList(world)) {
                    Profile profile = defined.get(name.toLowerCase(Locale.ROOT));
                    if (profile == null) {
                        plugin.getLogger().warning(path("worlds." + world) + " : profil inconnu « " + name + " », ignoré.");
                    } else {
                        list.add(profile);
                    }
                }
                // Les profils qui tuent passent en premier : les animaux retirés ne comptent plus pour les autres
                list.sort(Comparator.comparing((Profile p) -> !p.kill()));
                perWorld.put(world, list);
                all.addAll(list);
            }
        }
        ConfigurationSection ex = config.getConfigurationSection("exclusions");
        Exclusions exclusions = new Exclusions(
                ex == null || ex.getBoolean("tamed", true), ex == null || ex.getBoolean("named", true),
                ex == null || ex.getBoolean("love-mode", true), ex == null || ex.getBoolean("leashed", true),
                ex == null || ex.getBoolean("mounted", true), ex == null ? Set.of() : entityTypes(ex.getStringList("types"), path("exclusions.types")),
                ex == null ? List.of() : List.copyOf(ex.getStringList("metadata")), ex == null ? 0 : ex.getInt("younger-than"));
        int cycleTicks = Math.max(20, config.getInt("cycle-ticks", 600));
        // Lecture des chunks étalée sur spread-ticks : jamais plus que la moitié d'un cycle
        int spreadTicks = Math.max(1, Math.min(cycleTicks / 2, config.getInt("spread-ticks", 20)));
        return new Settings(cycleTicks, spreadTicks, perWorld, List.copyOf(all), exclusions,
                config.getStringList("random-movement-goals"));
    }

    private Profile profile(String name, ConfigurationSection section) {
        boolean animals = false;
        Set<EntityType> types = new HashSet<>();
        for (String type : section.getStringList("types")) {
            if (type.equalsIgnoreCase("category:animal")) {
                animals = true;
            } else {
                EntityType parsed = entityType(type);
                if (parsed == null) {
                    plugin.getLogger().warning(path("profiles." + name + ".types") + " : type inconnu « " + type + " », ignoré.");
                } else {
                    types.add(parsed);
                }
            }
        }
        int actions = 0;
        boolean kill = false;
        for (String action : section.getStringList("actions")) {
            switch (action.toLowerCase(Locale.ROOT)) {
                case "remove-random-movement" -> actions |= REMOVE_MOVE;
                case "disable-collisions" -> actions |= NO_COLLIDE;
                case "disable-breeding" -> actions |= NO_BREED;
                case "kill" -> kill = true;
                default -> plugin.getLogger().warning(path("profiles." + name + ".actions") + " : action inconnue « " + action + " », ignorée.");
            }
        }
        boolean sameChunk = "same-chunk".equalsIgnoreCase(section.getString("distance", ""));
        int count = section.getInt("count");
        if ((!animals && types.isEmpty()) || count < 2 || (actions == 0 && !kill)) {
            plugin.getLogger().warning(path("profiles." + name) + " : types, count (2 au moins) ou actions manquants, profil ignoré.");
            return null;
        }
        return new Profile(name, types, animals, count, sameChunk ? 0 : Math.max(1, section.getInt("distance", 5)), sameChunk,
                section.getBoolean("pure"), actions, kill);
    }

    private Set<EntityType> entityTypes(List<String> names, String where) {
        Set<EntityType> types = new HashSet<>();
        for (String name : names) {
            EntityType type = entityType(name);
            if (type == null) {
                plugin.getLogger().warning(where + " : type inconnu « " + name + " », ignoré.");
            } else {
                types.add(type);
            }
        }
        return types;
    }

    private static EntityType entityType(String name) {
        try {
            return EntityType.valueOf(name.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // ---------------------------------------------------------------- un cycle

    private void cycle() {
        Settings s = settings;
        Cycle previous = running;
        if (previous != null) {
            if (System.currentTimeMillis() - previous.startedMs < CYCLE_TIMEOUT_MS) {
                return;
            }
            plugin.getLogger().warning("Module elevage : un cycle n'a pas fini en 5 minutes, abandonné.");
        }
        Cycle cycle = new Cycle();
        running = cycle;
        int chunks = 0;
        for (World world : plugin.getServer().getWorlds()) {
            List<Profile> profiles = profilesOf(s, world.getName());
            if (profiles.isEmpty()) {
                continue;
            }
            Chunk[] loaded = world.getLoadedChunks();
            List<Snap> bucket = Collections.synchronizedList(new ArrayList<>());
            cycle.byWorld.put(world.getName(), bucket);
            for (Chunk chunk : loaded) {
                cycle.pending.incrementAndGet();
                // Étalé sur spread-ticks : sur un serveur à un seul fil, tous les chunks dans le même tick feraient un pic
                long delay = 1 + (chunks % s.spreadTicks());
                chunks++;
                try {
                    plugin.getServer().getRegionScheduler().runDelayed(plugin, world, chunk.getX(), chunk.getZ(),
                            t -> collect(cycle, chunk, bucket, s), delay);
                } catch (RuntimeException e) {
                    cycle.pending.decrementAndGet();
                }
            }
        }
        lastChunks = chunks;
        finishOne(cycle, s);
    }

    private List<Profile> profilesOf(Settings s, String world) {
        List<Profile> list = s.perWorld().get(world);
        return list != null ? list : s.perWorld().getOrDefault("default", List.of());
    }

    /** Sur le fil de la région du chunk : un cliché de chaque animal retenu. */
    private void collect(Cycle cycle, Chunk chunk, List<Snap> bucket, Settings s) {
        long start = System.nanoTime();
        try {
            if (chunk.isLoaded() && chunk.isEntitiesLoaded()) {
                List<Profile> profiles = profilesOf(s, chunk.getWorld().getName());
                for (Entity entity : chunk.getEntities()) {
                    if (entity instanceof Mob mob && mob.isValid() && matches(profiles, mob) && cycle.seen.add(mob.getUniqueId())) {
                        bucket.add(snapshot(mob, s.exclusions()));
                    }
                }
            }
        } catch (RuntimeException e) {
            plugin.getLogger().warning("Module elevage : chunk " + chunk.getX() + "," + chunk.getZ() + " ignoré : " + e);
        } finally {
            cycle.regionNanos.add(System.nanoTime() - start);
            finishOne(cycle, s);
        }
    }

    private static boolean matches(List<Profile> profiles, Mob mob) {
        for (Profile profile : profiles) {
            if (profile.matches(mob)) {
                return true;
            }
        }
        return false;
    }

    private Snap snapshot(Mob mob, Exclusions ex) {
        PersistentDataContainer data = mob.getPersistentDataContainer();
        Byte mark = data.get(markKey, PersistentDataType.BYTE);
        int marks = mark == null ? 0 : mark;
        boolean legacy = false;
        if (data.has(legacyData, PersistentDataType.STRING)) {
            marks |= REMOVE_MOVE | NO_COLLIDE;
            legacy = true;
        }
        if (data.has(legacyBreeding, PersistentDataType.BYTE)) {
            marks |= NO_BREED;
            legacy = true;
        }
        var at = mob.getLocation();
        return new Snap(mob, mob.getType(), at.getBlockX(), at.getBlockY(), at.getBlockZ(),
                mob.getTicksLived(), excluded(mob, ex), marks, legacy);
    }

    private static boolean excluded(Mob mob, Exclusions ex) {
        if ((ex.tamed() && mob instanceof Tameable t && t.isTamed()) || (ex.named() && mob.customName() != null)
                || (ex.leashed() && mob.isLeashed()) || (ex.mounted() && !mob.getPassengers().isEmpty())
                || (ex.loveMode() && mob instanceof Animals a && a.isLoveMode())
                || ex.types().contains(mob.getType()) || mob.getTicksLived() < ex.youngerThan()) {
            return true;
        }
        for (String key : ex.metadata()) {
            if (mob.hasMetadata(key)) {
                return true;
            }
        }
        return false;
    }

    private void finishOne(Cycle cycle, Settings s) {
        if (cycle.pending.decrementAndGet() == 0) {
            plugin.getServer().getAsyncScheduler().runNow(plugin, t -> analyse(cycle, s));
        }
    }

    // ---------------------------------------------------------------- regroupement

    /** Hors de tout fil de jeu : les groupes, puis ce qu'il faut poser ou tuer. */
    private void analyse(Cycle cycle, Settings s) {
        if (!plugin.isEnabled()) {
            return;
        }
        long start = System.nanoTime();
        int total = 0;
        int groupsHit = 0;
        List<Snap> toApply = new ArrayList<>();
        try {
            for (Map.Entry<String, List<Snap>> entry : cycle.byWorld.entrySet()) {
                List<Snap> alive = new ArrayList<>(entry.getValue());
                total += alive.size();
                for (Profile profile : profilesOf(s, entry.getKey())) {
                    List<Snap> pool = new ArrayList<>();
                    for (Snap snap : alive) {
                        if ((profile.animals() && snap.mob instanceof Animals) || profile.types().contains(snap.type)) {
                            pool.add(snap);
                        }
                    }
                    for (List<Snap> group : ElevageGroups.groups(pool, profile.count(), profile.distance(), profile.sameChunk(), profile.pure())) {
                        groupsHit++;
                        if (profile.kill()) {
                            trim(group, profile.count(), alive);
                        } else {
                            for (Snap snap : group) {
                                if (!snap.excluded && !snap.kill) {
                                    snap.wanted |= profile.actions();
                                }
                            }
                        }
                    }
                }
                for (Snap snap : entry.getValue()) {
                    if (snap.kill || snap.wanted != (snap.marks & (REMOVE_MOVE | NO_COLLIDE | NO_BREED)) || snap.legacy
                            || needsReapply(snap)) {
                        toApply.add(snap);
                    }
                }
            }
        } catch (RuntimeException e) {
            plugin.getLogger().warning("Module elevage : cycle abandonné : " + e);
        }
        long analysisNanos = System.nanoTime() - start;
        int kills = 0;
        for (Snap snap : toApply) {
            if (snap.kill) {
                kills++;
            }
            snap.mob.getScheduler().run(plugin, t -> applyOne(snap), null);
        }
        cycles.increment();
        scanned.add(total);
        grouped.add(groupsHit);
        killed.add(kills);
        applied.add(toApply.size() - kills);
        regionNanosTotal.add(cycle.regionNanos.sum());
        analysisNanosTotal.add(analysisNanos);
        lastScanned = total;
        lastKilled = kills;
        lastApplied = toApply.size() - kills;
        lastRegionMs = cycle.regionNanos.sum() / 1_000_000;
        lastAnalysisMs = analysisNanos / 1_000_000;
        lastWallMs = (System.nanoTime() - cycle.startedNanos) / 1_000_000;
        if (running == cycle) {
            running = null;
        }
    }

    /** Un animal qui doit avoir perdu ses déplacements mais dont l'objectif est revenu (chunk rechargé). */
    private static boolean needsReapply(Snap snap) {
        return (snap.wanted & REMOVE_MOVE) != 0 && !REMOVED_GOALS.containsKey(snap.mob);
    }

    /** Tue le surplus du groupe, les plus jeunes d'abord, jusqu'à ce qu'il en reste « count - 1 ». */
    private static void trim(List<Snap> group, int count, List<Snap> alive) {
        List<Snap> ordered = new ArrayList<>(group);
        ordered.sort(Comparator.comparingInt(snap -> snap.ticks));
        int size = group.size();
        for (Snap snap : ordered) {
            if (size < count) {
                break;
            }
            if (!snap.excluded) {
                snap.kill = true;
                size--;
            }
        }
        alive.removeIf(snap -> snap.kill);
    }

    // ---------------------------------------------------------------- sur le fil de l'animal

    private void applyOne(Snap snap) {
        Mob mob = snap.mob;
        if (!mob.isValid()) {
            return;
        }
        if (snap.kill) {
            // Nommé ou apprivoisé entre-temps : épargné
            if (!excluded(mob, settings.exclusions())) {
                mob.setHealth(0);
            }
            return;
        }
        int wanted = snap.wanted;
        int marks = snap.marks;
        if ((wanted & REMOVE_MOVE) != 0) {
            if (!REMOVED_GOALS.containsKey(mob)) {
                REMOVED_GOALS.put(mob, removeMovement(mob));
            }
        } else if (REMOVED_GOALS.containsKey(mob)) {
            restoreMovement(mob, REMOVED_GOALS.remove(mob));
        }
        if ((wanted & NO_COLLIDE) != 0) {
            if (mob.isCollidable()) {
                mob.setCollidable(false);
            }
        } else if ((marks & NO_COLLIDE) != 0 && !mob.isCollidable()) {
            mob.setCollidable(true);
        }
        PersistentDataContainer data = mob.getPersistentDataContainer();
        if (wanted == 0) {
            data.remove(markKey);
        } else {
            data.set(markKey, PersistentDataType.BYTE, (byte) wanted);
        }
        if (snap.legacy) {
            data.remove(legacyData);
            data.remove(legacyBreeding);
        }
    }

    // ---------------------------------------------------------------- objectifs de déplacement (serveur)

    private void openGoals(List<String> names) {
        getHandle = null;
        goalClasses = List.of();
        try {
            Class<?> craftMob = Class.forName("org.bukkit.craftbukkit.entity.CraftMob");
            getHandle = craftMob.getMethod("getHandle");
            Class<?> nmsMob = Class.forName("net.minecraft.world.entity.Mob");
            goalSelectorField = nmsMob.getDeclaredField("goalSelector");
            goalSelectorField.setAccessible(true);
            Class<?> selector = Class.forName(GOAL_PACKAGE + "GoalSelector");
            Class<?> goal = Class.forName(GOAL_PACKAGE + "Goal");
            availableGoals = selector.getMethod("getAvailableGoals");
            addGoal = selector.getMethod("addGoal", int.class, goal);
            removeGoal = selector.getMethod("removeGoal", goal);
            Class<?> wrapped = Class.forName(GOAL_PACKAGE + "WrappedGoal");
            wrappedGoal = wrapped.getMethod("getGoal");
            wrappedPriority = wrapped.getMethod("getPriority");
            List<Class<?>> classes = new ArrayList<>();
            for (String name : names) {
                try {
                    classes.add(Class.forName(GOAL_PACKAGE + name));
                } catch (ClassNotFoundException e) {
                    plugin.getLogger().warning(path("random-movement-goals") + " : objectif inconnu « " + name + " », ignoré.");
                }
            }
            goalClasses = classes;
        } catch (ReflectiveOperationException | RuntimeException e) {
            getHandle = null;
            plugin.getLogger().warning("Module elevage : objectifs de déplacement du serveur introuvables (" + e
                    + "), l'action remove-random-movement est sans effet.");
        }
    }

    /** Retire les déplacements au hasard de l'animal ; rend ce qu'il faut pour les remettre. */
    private List<Object[]> removeMovement(Mob mob) {
        List<Object[]> removed = new ArrayList<>();
        if (getHandle == null) {
            return removed;
        }
        try {
            Object selector = goalSelectorField.get(getHandle.invoke(mob));
            for (Object wrapped : new ArrayList<>((java.util.Collection<?>) availableGoals.invoke(selector))) {
                Object goal = wrappedGoal.invoke(wrapped);
                for (Class<?> random : goalClasses) {
                    if (random.isInstance(goal)) {
                        removed.add(new Object[] {goal, wrappedPriority.invoke(wrapped)});
                        removeGoal.invoke(selector, goal);
                        break;
                    }
                }
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            plugin.getLogger().warning("Module elevage : déplacements non retirés : " + e);
        }
        goalsRemoved.add(removed.size());
        return removed;
    }

    private void restoreMovement(Mob mob, List<Object[]> removed) {
        if (getHandle == null || removed == null || removed.isEmpty()) {
            return;
        }
        try {
            Object selector = goalSelectorField.get(getHandle.invoke(mob));
            for (Object[] goal : removed) {
                addGoal.invoke(selector, (int) goal[1], goal[0]);
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            plugin.getLogger().warning("Module elevage : déplacements non rendus : " + e);
        }
    }

    // ---------------------------------------------------------------- reproduction bloquée

    private boolean breedingBlocked(Entity entity) {
        PersistentDataContainer data = entity.getPersistentDataContainer();
        Byte mark = data.get(markKey, PersistentDataType.BYTE);
        return (mark != null && (mark & NO_BREED) != 0) || data.has(legacyBreeding, PersistentDataType.BYTE);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onLove(EntityEnterLoveModeEvent event) {
        if (!breedingBlocked(event.getEntity())) {
            return;
        }
        event.setCancelled(true);
        if (event.getHumanEntity() instanceof Player player) {
            long now = System.currentTimeMillis();
            Long last = lastMessage.put(player.getUniqueId(), now);
            if (last == null || now - last > MESSAGE_GAP_MS) {
                send(player, "breeding-disabled");
            }
            if (lastMessage.size() > 512) {
                lastMessage.values().removeIf(time -> now - time > 10_000);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreed(EntityBreedEvent event) {
        if (breedingBlocked(event.getMother()) && breedingBlocked(event.getFather())) {
            event.setCancelled(true);
        }
    }

    // ---------------------------------------------------------------- /shtweaks elevage

    @Override
    protected boolean hasCommand() {
        return true;
    }

    @Override
    protected void command(CommandSender sender, String[] args) {
        if (args.length != 1 || !args[0].equalsIgnoreCase("stats")) {
            send(sender, "usage");
            return;
        }
        long n = Math.max(1, cycles.sum());
        send(sender, "stats",
                "cycles", String.valueOf(cycles.sum()),
                "scanned", String.valueOf(lastScanned),
                "chunks", String.valueOf(lastChunks),
                "wall", String.valueOf(lastWallMs),
                "region", String.valueOf(lastRegionMs),
                "analysis", String.valueOf(lastAnalysisMs),
                "killed", String.valueOf(killed.sum()),
                "applied", String.valueOf(applied.sum()),
                "goals", String.valueOf(goalsRemoved.sum()),
                "groups", String.valueOf(grouped.sum()),
                "avgregion", String.format(Locale.ROOT, "%.1f", regionNanosTotal.sum() / 1e6 / n),
                "avganalysis", String.format(Locale.ROOT, "%.1f", analysisNanosTotal.sum() / 1e6 / n));
    }

    @Override
    protected List<String> complete(CommandSender sender, String[] args) {
        return args.length == 1 ? List.of("stats") : List.of();
    }
}
