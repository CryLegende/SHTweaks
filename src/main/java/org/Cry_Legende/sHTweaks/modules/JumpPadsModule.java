package org.Cry_Legende.sHTweaks.modules;

import org.Cry_Legende.sHTweaks.Module;
import org.Cry_Legende.socle.NomsJeu;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.event.world.WorldUnloadEvent;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.StringUtil;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.LongAdder;

/**
 * Plaques de saut : une plaque de pression ou un bloc de slime lance le joueur qui marche dessus. Physique du lancer :
 * trajectoire d'un bloc qui tombe (gravité 0.04, frottement 0.98), simulée à chaque tick sur le joueur, sans entité.
 * <p>
 * Les déplacements arrivent de plusieurs fils de région à la fois : plaques, cases et joueurs lancés sont dans des
 * collections concurrentes, et le cercle de particules lit les joueurs une seule fois par passage.
 */
public final class JumpPadsModule extends Module {

    private static final double GRAVITY = 0.04;
    private static final double DRAG = 0.98;
    private static final double POWER_DIVISOR = 15.0;
    private static final int MAX_FLIGHT_TICKS = 400;
    // Sous-commandes dans l'ordre d'affichage de la ligne d'usage
    private static final List<String> SUBCOMMANDS = List.of("create", "delete", "set", "info", "list", "stats");

    private final Map<String, JumpPad> pads = new ConcurrentHashMap<>();
    // Cases (clé de bloc) où se trouve une plaque, par monde : filtre rapide pour PlayerMoveEvent
    private final Map<String, Set<Long>> padCells = new ConcurrentHashMap<>();
    // Mondes des plaques (vide : pas chargé), cherchés de nouveau quand un monde se charge ou se décharge
    private final Map<String, Optional<World>> worlds = new ConcurrentHashMap<>();
    private final Set<UUID> launched = ConcurrentHashMap.newKeySet();
    private final Set<UUID> fallProtected = ConcurrentHashMap.newKeySet();
    // Joueurs à qui le module a donné allowFlight pour la durée du vol
    private final Set<UUID> flightGranted = ConcurrentHashMap.newKeySet();
    private final Set<BukkitTask> flights = ConcurrentHashMap.newKeySet();
    /** Traînées des plaques déjà cherchées, par leur nom : un nom faux n'est signalé qu'une fois. */
    private final Map<String, Particle> trails = new ConcurrentHashMap<>();
    // Plaques illisibles de jumppads/pads.yml, réécrites telles quelles à la sauvegarde
    private final Map<String, Object> unreadablePads = new ConcurrentHashMap<>();
    /** Une plaque a changé depuis la dernière écriture du fichier. */
    private final AtomicBoolean unsaved = new AtomicBoolean();
    private File padsFile;

    private double maxPower;
    private boolean launchWalking;
    private boolean blockTeleporting;
    private boolean trailEnabled;
    private Particle.DustOptions trailDust;
    private int trailDensity;
    /** null : aucun son au départ. */
    private Sound sound;
    private boolean soundWorld;
    private float soundVolume;
    private float soundPitch;
    private boolean visualizerEnabled;
    private Particle visualizerParticle;
    private Particle.DustOptions visualizerDust;
    private double visualizerRadius;
    private double visualizerViewDistanceSquared;
    private double visualizerSpeed;
    private double visualizerAngle;
    private Particle launchParticle;
    private int launchCount;
    private boolean cleanUp;

    private final LongAdder moves = new LongAdder();
    private final LongAdder sampledMoves = new LongAdder();
    private final LongAdder sampledNanos = new LongAdder();
    private final LongAdder launches = new LongAdder();
    private final LongAdder passes = new LongAdder();
    private final LongAdder passNanos = new LongAdder();
    private long startedAt;

    @Override
    protected void load(ConfigurationSection c) {
        maxPower = c.getDouble("max-power", 50);
        launchWalking = c.getBoolean("launch-in-walking-direction", true);
        blockTeleporting = c.getBoolean("block-teleporting", true);
        trailEnabled = c.getBoolean("trail.enabled", true);
        trailDust = new Particle.DustOptions(parseColor("trail.color", c.getString("trail.color", "red")), 1.0f);
        trailDensity = Math.max(1, c.getInt("trail.density", 1));
        String soundName = c.getString("sound.name", "entity.wind_charge.wind_burst");
        sound = c.getBoolean("sound.enabled", true) ? Sounds.sound(soundName) : null;
        if (sound == null && c.getBoolean("sound.enabled", true) && !Sounds.silent(soundName)) {
            warn("sound.name", "son inconnu « " + soundName + " », ignoré.");
        }
        soundWorld = c.getBoolean("sound.world", false);
        soundVolume = (float) c.getDouble("sound.volume", 0.7);
        soundPitch = (float) c.getDouble("sound.pitch", 1.1);
        visualizerEnabled = c.getBoolean("visualizer.enabled", true);
        visualizerParticle = parseParticle(c.getString("visualizer.particle", "DUST"), Particle.DUST);
        visualizerDust = new Particle.DustOptions(parseColor("visualizer.color", c.getString("visualizer.color", "red")), 1.0f);
        visualizerRadius = c.getDouble("visualizer.radius", 0.5);
        double viewDistance = c.getDouble("visualizer.view-distance", 32);
        visualizerViewDistanceSquared = viewDistance * viewDistance;
        visualizerSpeed = c.getDouble("visualizer.rotation-speed", 2);
        launchParticle = null;
        launchCount = Math.max(1, c.getInt("launch-particle.count", 1));
        if (c.getBoolean("launch-particle.enabled", true)) {
            launchParticle = parseParticle(c.getString("launch-particle.particle", "GUST"), null);
            if (launchParticle == Particle.DUST) {
                warn("launch-particle.particle", "la particule « DUST » demande une couleur, prenez-en une sans (GUST, CLOUD, POOF…).");
                launchParticle = null;
            }
        }
        cleanUp = c.getBoolean("clean-up", true);

        padsFile = new File(plugin.getDataFolder(), "jumppads/pads.yml");
        loadPads();
        startedAt = System.nanoTime();
        repeat(this::drawVisualizers, 40L, 2L);
        plugin.getLogger().info("jumppads : " + pads.size() + " plaques de saut chargées.");
    }

    @Override
    protected void unload() {
        for (BukkitTask flight : flights) {
            flight.cancel();
        }
        flights.clear();
        for (UUID uuid : flightGranted) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && player.getGameMode() != GameMode.CREATIVE && player.getGameMode() != GameMode.SPECTATOR) {
                player.setFlying(false);
                player.setAllowFlight(false);
            }
        }
        flightGranted.clear();
        launched.clear();
        fallProtected.clear();
        savePads();
    }

    // ------------------------------------------------------------------ données

    private void loadPads() {
        YamlConfiguration yaml = new YamlConfiguration();
        if (padsFile.exists()) {
            try {
                yaml.load(padsFile);
            } catch (IOException | InvalidConfigurationException e) {
                // Le module ne démarre pas : partir d'une liste vide effacerait toutes les plaques à la première écriture
                throw new IllegalStateException("jumppads/pads.yml illisible", e);
            }
        }
        ConfigurationSection root = yaml.getConfigurationSection("JumpPads");
        if (root == null) {
            return;
        }
        for (String key : root.getKeys(false)) {
            JumpPad pad = JumpPad.fromConfig(key, root.getConfigurationSection(key));
            if (pad == null) {
                plugin.getLogger().warning("jumppads : plaque illisible ignorée (gardée telle quelle dans pads.yml) : " + key);
                unreadablePads.put(key, plain(root.get(key)));
                continue;
            }
            pads.put(pad.key(), pad);
            indexPad(pad);
        }
    }

    // Sections converties en Map : une ConfigurationSection posée telle quelle dans une autre configuration se sauve mal
    private static Object plain(Object value) {
        if (value instanceof ConfigurationSection section) {
            Map<String, Object> map = new LinkedHashMap<>();
            for (String key : section.getKeys(false)) {
                map.put(key, plain(section.get(key)));
            }
            return map;
        }
        return value;
    }

    private void indexPad(JumpPad pad) {
        padCells.computeIfAbsent(pad.world, world -> ConcurrentHashMap.newKeySet()).add(cell(pad.x, pad.y, pad.z));
    }

    // Clé d'une case : 26 bits pour x et z, 12 bits pour y
    private static long cell(int x, int y, int z) {
        return ((long) x & 0x3FFFFFF) << 38 | ((long) z & 0x3FFFFFF) << 12 | (y & 0xFFF);
    }

    /** Retire la plaque de la liste et du filtre des déplacements ; faux s'il n'y en a pas à cet endroit. */
    private boolean removePad(String key) {
        JumpPad pad = pads.remove(key);
        if (pad == null) {
            return false;
        }
        Set<Long> cells = padCells.get(pad.world);
        if (cells != null) {
            cells.remove(cell(pad.x, pad.y, pad.z));
        }
        return true;
    }

    /** Une plaque a changé : le fichier est récrit hors du fil du jeu. */
    private void saveSoon() {
        unsaved.set(true);
        plugin.getServer().getAsyncScheduler().runNow(plugin, task -> savePads());
    }

    private synchronized void savePads() {
        if (!unsaved.getAndSet(false)) {
            return;
        }
        YamlConfiguration yaml = new YamlConfiguration();
        ConfigurationSection root = yaml.createSection("JumpPads");
        for (JumpPad pad : pads.values()) {
            pad.save(root.createSection(pad.key()));
        }
        unreadablePads.forEach(root::set);
        try {
            DataFiles.write(padsFile.toPath(), yaml.saveToString());
        } catch (IOException e) {
            plugin.getLogger().severe("jumppads : sauvegarde de pads.yml impossible : " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ lancement

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        // Un déplacement sur 64 est chronométré : le coût du filtre se lit dans /shtweaks jumppads stats
        moves.increment();
        if ((System.nanoTime() >> 3 & 63) != 0) {
            handleMove(event);
            return;
        }
        long started = System.nanoTime();
        handleMove(event);
        sampledMoves.increment();
        sampledNanos.add(System.nanoTime() - started);
    }

    private void handleMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        Location to = event.getTo();
        Set<Long> cells = padCells.get(to.getWorld().getName());
        if (cells == null || launched.contains(player.getUniqueId())) {
            return;
        }
        // Sort tout de suite si ni la case du joueur ni celle du dessous ne porte de plaque
        int bx = to.getBlockX(), by = to.getBlockY(), bz = to.getBlockZ();
        if (!cells.contains(cell(bx, by, bz)) && !cells.contains(cell(bx, by - 1, bz))) {
            return;
        }
        if (player.getGameMode() == GameMode.SPECTATOR || player.isFlying() || player.isInsideVehicle()) {
            return;
        }
        Block padBlock = to.getBlock();
        JumpPad pad = pads.get(JumpPad.key(padBlock.getLocation()));
        if (pad == null) {
            padBlock = padBlock.getRelative(0, -1, 0);
            pad = pads.get(JumpPad.key(padBlock.getLocation()));
        }
        if (pad == null || padBlock.getType() != pad.plate) {
            return;
        }
        String required = pad.permission;
        if (!has(player, "use") || (required != null && !player.hasPermission(required))) {
            return;
        }
        launch(player, pad, event.getFrom(), to);
    }

    private void launch(Player player, JumpPad pad, Location from, Location to) {
        Location aim = player.getLocation().clone();
        Double direction = pad.direction;
        if (direction != null) {
            aim.setYaw(direction.floatValue());
        } else if (launchWalking) {
            Vector walk = to.toVector().subtract(from.toVector()).setY(0);
            if (walk.lengthSquared() > 1.0E-4) {
                aim.setDirection(walk);
            }
        }
        aim.setPitch((float) -pad.angle);
        Vector velocity = aim.getDirection().normalize().multiply(pad.power / POWER_DIVISOR);

        UUID uuid = player.getUniqueId();
        if (!launched.add(uuid)) {
            return;
        }
        launches.increment();
        fallProtected.add(uuid);
        // Sans ça, le serveur expulse pour « vol » pendant la montée (allow-flight=false)
        boolean grantedFlight = !player.getAllowFlight();
        if (grantedFlight) {
            player.setAllowFlight(true);
            flightGranted.add(uuid);
        }
        playLaunchFeedback(player);
        Flight flight = new Flight(player, velocity, resolveTrail(pad), grantedFlight);
        flight.task = plugin.getServer().getScheduler().runTaskTimer(plugin, flight, 0L, 1L);
        flights.add(flight.task);
    }

    /** Un vol : simulé à chaque tick jusqu'à l'atterrissage, puis la protection de chute dure encore une seconde. */
    private final class Flight implements Runnable {
        private final Player player;
        private final Vector motion;
        private final Particle trail;
        private final boolean grantedFlight;
        private BukkitTask task;
        private int ticks;

        Flight(Player player, Vector velocity, Particle trail, boolean grantedFlight) {
            this.player = player;
            this.motion = velocity.clone();
            this.trail = trail;
            this.grantedFlight = grantedFlight;
        }

        @Override
        public void run() {
            ticks++;
            boolean landed = ticks > 4 && player.isOnGround();
            if (!player.isOnline() || player.isDead() || landed || player.isInWater() || player.isInLava()
                    || player.isGliding() || player.getGameMode() == GameMode.SPECTATOR || ticks > MAX_FLIGHT_TICKS) {
                finish();
                return;
            }
            player.setVelocity(motion);
            player.setFallDistance(0f);
            if (trail != null) {
                Location at = player.getLocation();
                if (trail == Particle.DUST) {
                    at.getWorld().spawnParticle(Particle.DUST, at, trailDensity, 0.1, 0.1, 0.1, 0, trailDust);
                } else {
                    at.getWorld().spawnParticle(trail, at, trailDensity, 0.1, 0.1, 0.1, 0);
                }
            }
            motion.setY(motion.getY() - GRAVITY);
            motion.multiply(DRAG);
        }

        private void finish() {
            task.cancel();
            flights.remove(task);
            UUID uuid = player.getUniqueId();
            launched.remove(uuid);
            flightGranted.remove(uuid);
            if (grantedFlight && player.isOnline()
                    && player.getGameMode() != GameMode.CREATIVE && player.getGameMode() != GameMode.SPECTATOR) {
                player.setFlying(false);
                player.setAllowFlight(false);
            }
            // Protection de chute encore une seconde après l'atterrissage
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (!launched.contains(uuid)) {
                    fallProtected.remove(uuid);
                }
            }, 20L);
        }
    }

    private Particle resolveTrail(JumpPad pad) {
        String particle = pad.particle;
        if (particle != null) {
            return particle.equalsIgnoreCase("NONE") ? null
                    : trails.computeIfAbsent(particle, name -> parseParticle(name, Particle.DUST));
        }
        return trailEnabled ? Particle.DUST : null;
    }

    private void playLaunchFeedback(Player player) {
        Location loc = player.getLocation();
        if (launchParticle != null) {
            loc.getWorld().spawnParticle(launchParticle, loc.getX(), loc.getY() + 0.2, loc.getZ(), launchCount, 0.2, 0.05, 0.2, 0.0);
        }
        if (sound != null) {
            if (soundWorld) {
                loc.getWorld().playSound(loc, sound, SoundCategory.PLAYERS, soundVolume, soundPitch);
            } else {
                player.playSound(loc, sound, SoundCategory.PLAYERS, soundVolume, soundPitch);
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onFall(EntityDamageEvent event) {
        if (event.getCause() == EntityDamageEvent.DamageCause.FALL && fallProtected.contains(event.getEntity().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        if (!blockTeleporting || !launched.contains(event.getPlayer().getUniqueId())) {
            return;
        }
        PlayerTeleportEvent.TeleportCause cause = event.getCause();
        if (cause == PlayerTeleportEvent.TeleportCause.ENDER_PEARL || cause == PlayerTeleportEvent.TeleportCause.CONSUMABLE_EFFECT) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        launched.remove(uuid);
        fallProtected.remove(uuid);
        flightGranted.remove(uuid);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        if (cleanUp && !pads.isEmpty() && removePad(JumpPad.key(event.getBlock().getLocation()))) {
            saveSoon();
            send(event.getPlayer(), "broken");
        }
    }

    @EventHandler
    public void onWorldLoad(WorldLoadEvent event) {
        worlds.clear();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldUnload(WorldUnloadEvent event) {
        worlds.clear();
    }

    // ------------------------------------------------------------------ cercle de particules

    /**
     * Dessine le cercle au-dessus de chaque plaque qu'un joueur voit. Les joueurs de chaque monde sont lus une seule
     * fois par passage (positions en tableau), puis comparés à chaque plaque du monde.
     */
    private void drawVisualizers() {
        if (!visualizerEnabled || pads.isEmpty()) {
            return;
        }
        long started = System.nanoTime();
        visualizerAngle = (visualizerAngle + visualizerSpeed * 0.1) % (Math.PI * 2);
        double dx = Math.cos(visualizerAngle) * visualizerRadius;
        double dz = Math.sin(visualizerAngle) * visualizerRadius;
        Map<String, List<JumpPad>> byWorld = new LinkedHashMap<>();
        for (JumpPad pad : pads.values()) {
            byWorld.computeIfAbsent(pad.world, world -> new ArrayList<>()).add(pad);
        }
        for (Map.Entry<String, List<JumpPad>> entry : byWorld.entrySet()) {
            World world = worlds.computeIfAbsent(entry.getKey(), name -> Optional.ofNullable(Bukkit.getWorld(name))).orElse(null);
            if (world == null) {
                continue;
            }
            List<Player> players = world.getPlayers();
            if (players.isEmpty()) {
                continue;
            }
            int n = players.size();
            double[] px = new double[n];
            double[] py = new double[n];
            double[] pz = new double[n];
            for (int i = 0; i < n; i++) {
                Player player = players.get(i);
                px[i] = player.getX();
                py[i] = player.getY();
                pz[i] = player.getZ();
            }
            for (JumpPad pad : entry.getValue()) {
                if (!world.isChunkLoaded(pad.x >> 4, pad.z >> 4)) {
                    continue;
                }
                double cx = pad.x + 0.5;
                double cy = pad.y + (pad.plate == Material.SLIME_BLOCK ? 1.05 : 0.1);
                double cz = pad.z + 0.5;
                boolean watched = false;
                for (int i = 0; i < n; i++) {
                    double ex = px[i] - cx;
                    double ey = py[i] - cy;
                    double ez = pz[i] - cz;
                    if (ex * ex + ey * ey + ez * ez < visualizerViewDistanceSquared) {
                        watched = true;
                        break;
                    }
                }
                if (watched) {
                    spawnVisualizer(world, cx + dx, cy, cz + dz);
                    spawnVisualizer(world, cx - dx, cy, cz - dz);
                }
            }
        }
        passes.increment();
        passNanos.add(System.nanoTime() - started);
    }

    private void spawnVisualizer(World world, double x, double y, double z) {
        if (visualizerParticle == Particle.DUST) {
            world.spawnParticle(Particle.DUST, x, y, z, 1, 0, 0, 0, 0, visualizerDust);
        } else {
            world.spawnParticle(visualizerParticle, x, y, z, 1, 0, 0, 0, 0);
        }
    }

    // ------------------------------------------------------------------ commandes

    @Override
    protected boolean hasCommand() {
        return true;
    }

    @Override
    protected void command(CommandSender sender, String[] args) {
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        if (!SUBCOMMANDS.contains(sub)) {
            send(sender, "usage", "subs", String.join(text("usage-separator"), SUBCOMMANDS));
            return;
        }
        switch (sub) {
            case "list" -> {
                send(sender, "list-header", "count", String.valueOf(pads.size()));
                pads.values().stream().limit(50).forEach(pad -> send(sender, "list-line",
                        "world", pad.world, "x", String.valueOf(pad.x), "y", String.valueOf(pad.y),
                        "z", String.valueOf(pad.z), "power", fmt(pad.power), "angle", fmt(pad.angle)));
            }
            case "stats" -> send(sender, "stats", "stats", stats());
            default -> {
                if (sender instanceof Player player) {
                    handleBlockCommand(player, sub, args);
                } else {
                    send(sender, "player-only");
                }
            }
        }
    }

    private void handleBlockCommand(Player player, String sub, String[] args) {
        Block target = player.getTargetBlockExact(5);
        if (target == null || !isPadMaterial(target.getType())) {
            Block under = player.getLocation().getBlock();
            target = isPadMaterial(under.getType()) ? under : under.getRelative(0, -1, 0);
        }
        if (!isPadMaterial(target.getType())) {
            send(player, sub.equals("create") ? "invalid-target" : "not-a-pad");
            return;
        }
        String key = JumpPad.key(target.getLocation());
        JumpPad pad = pads.get(key);
        if (sub.equals("create")) {
            create(player, target, key, pad, args);
            return;
        }
        if (pad == null) {
            send(player, "not-a-pad");
            return;
        }
        switch (sub) {
            case "delete" -> {
                removePad(key);
                saveSoon();
                send(player, "deleted");
            }
            case "info" -> {
                Double direction = pad.direction;
                String particle = pad.particle;
                send(player, "info", "world", pad.world, "x", String.valueOf(pad.x),
                        "y", String.valueOf(pad.y), "z", String.valueOf(pad.z), "plate", pad.plate.name(),
                        "power", fmt(pad.power), "angle", fmt(pad.angle),
                        "direction", direction == null ? text("info-direction-auto") : fmt(direction),
                        "particle", particle == null ? text("info-particle-default") : particle);
            }
            default -> setField(player, pad, args);
        }
    }

    private void create(Player player, Block target, String key, JumpPad existing, String[] args) {
        if (existing != null) {
            send(player, "already-exists");
            return;
        }
        Double power = args.length > 1 ? parseDouble(player, args[1]) : Double.valueOf(10);
        Double angle = args.length > 2 ? parseDouble(player, args[2]) : Double.valueOf(45);
        if (power == null || angle == null) {
            return;
        }
        if (Math.abs(power) > maxPower && !has(player, "bypass.maxpower")) {
            send(player, "max-power", "max", fmt(maxPower));
            return;
        }
        JumpPad pad = new JumpPad(target.getWorld().getName(), target.getX(), target.getY(), target.getZ());
        pad.plate = target.getType();
        pad.power = power;
        pad.angle = angle;
        if (args.length > 3 && !args[3].equalsIgnoreCase("auto")) {
            pad.direction = args[3].equalsIgnoreCase("here") ? Double.valueOf(player.getLocation().getYaw()) : parseDouble(player, args[3]);
            if (pad.direction == null) {
                return;
            }
        }
        pad.owners.add(player.getUniqueId().toString());
        pads.put(key, pad);
        indexPad(pad);
        saveSoon();
        send(player, "created", "power", fmt(power), "angle", fmt(angle));
    }

    private void setField(Player player, JumpPad pad, String[] args) {
        if (args.length < 3) {
            send(player, "set-usage");
            return;
        }
        String field = args[1].toLowerCase(Locale.ROOT);
        String value = args[2];
        boolean none = value.equalsIgnoreCase("none");
        switch (field) {
            case "power" -> {
                Double v = parseDouble(player, value);
                if (v == null) {
                    return;
                }
                if (Math.abs(v) > maxPower && !has(player, "bypass.maxpower")) {
                    send(player, "max-power", "max", fmt(maxPower));
                    return;
                }
                pad.power = v;
            }
            case "angle" -> {
                Double v = parseDouble(player, value);
                if (v == null) {
                    return;
                }
                pad.angle = v;
            }
            case "direction" -> {
                if (none || value.equalsIgnoreCase("auto")) {
                    pad.direction = null;
                } else if (value.equalsIgnoreCase("here")) {
                    pad.direction = (double) player.getLocation().getYaw();
                } else {
                    Double v = parseDouble(player, value);
                    if (v == null) {
                        return;
                    }
                    pad.direction = v;
                }
            }
            case "particle" -> {
                if (!none && parseParticle(value, null) == null) {
                    send(player, "invalid-particle", "value", value);
                    return;
                }
                pad.particle = none ? "NONE" : value.toUpperCase(Locale.ROOT);
            }
            case "permission" -> pad.permission = none ? null : value;
            default -> {
                send(player, "set-usage");
                return;
            }
        }
        saveSoon();
        send(player, "set", "key", field, "value", value);
    }

    @Override
    protected List<String> complete(CommandSender sender, String[] args) {
        if (args.length == 1) {
            return StringUtil.copyPartialMatches(args[0], SUBCOMMANDS, new ArrayList<>());
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("set")) {
            return StringUtil.copyPartialMatches(args[1], List.of("power", "angle", "direction", "particle", "permission"), new ArrayList<>());
        }
        if (args.length == 4 && args[0].equalsIgnoreCase("create")) {
            return StringUtil.copyPartialMatches(args[3], List.of("auto", "here"), new ArrayList<>());
        }
        return Collections.emptyList();
    }

    // ------------------------------------------------------------------ utilitaires

    /** Résumé des compteurs depuis le démarrage du module. */
    private String stats() {
        long sampled = sampledMoves.sum();
        long n = passes.sum();
        return String.format(Locale.ROOT,
                "%d min, %d plaques, %d déplacements examinés (%.2f µs chacun, un sur 64 mesuré), %d lancers, "
                        + "cercles : %.1f µs par passage",
                (System.nanoTime() - startedAt) / 60_000_000_000L, pads.size(), moves.sum(),
                sampled == 0 ? 0.0 : sampledNanos.sum() / 1000.0 / sampled, launches.sum(),
                n == 0 ? 0.0 : passNanos.sum() / 1000.0 / n);
    }

    private static boolean isPadMaterial(Material material) {
        return material == Material.SLIME_BLOCK || Tag.PRESSURE_PLATES.isTagged(material);
    }

    private Double parseDouble(CommandSender sender, String raw) {
        Double value = number(raw);
        if (value == null) {
            send(sender, "invalid-number", "value", raw);
        }
        return value;
    }

    /** Le nombre écrit, null s'il n'en est pas un. « NaN » et « Infinity », que Java accepte, lanceraient le joueur nulle part. */
    static Double number(String raw) {
        try {
            double value = Double.parseDouble(raw);
            return Double.isFinite(value) ? value : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String fmt(double value) {
        return value == Math.rint(value) ? String.valueOf((long) value) : String.format(Locale.ROOT, "%.1f", value);
    }

    /**
     * Accepte les anciens noms de particules (REDSTONE, SLIME), les noms en capitales et les identifiants du jeu. Une
     * particule inconnue, ou qui demande plus qu'une couleur (un bloc, un objet...), est signalée et remplacée.
     */
    private Particle parseParticle(String name, Particle fallback) {
        if (name == null) {
            return fallback;
        }
        String upper = name.toUpperCase(Locale.ROOT);
        if (upper.equals("REDSTONE")) {
            return Particle.DUST;
        }
        if (upper.equals("SLIME")) {
            return Particle.ITEM_SLIME;
        }
        Particle particle = NomsJeu.particule(name, plugin.getLogger(), "modules/jumppads.yml › particule de plaque de saut");
        if (particle != null && particle != Particle.DUST && particle.getDataType() != Void.class) {
            plugin.getLogger().warning("jumppads : la particule « " + name + " » demande des données, prenez-en une sans (GUST, CLOUD, POOF…).");
            particle = null;
        }
        return particle == null ? fallback : particle;
    }

    /** Couleur #RRGGBB ou nom de couleur ; illisible, rouge avec un avertissement. */
    private Color parseColor(String key, String raw) {
        try {
            if (raw.startsWith("#") && raw.length() == 7) {
                return Color.fromRGB(Integer.parseInt(raw.substring(1), 16));
            }
            if (Color.class.getField(raw.toUpperCase(Locale.ROOT)).get(null) instanceof Color color) {
                return color;
            }
        } catch (NumberFormatException | ReflectiveOperationException e) {
            // avertissement ci-dessous
        }
        warn(key, "couleur « " + raw + " » illisible (nom de couleur ou #RRGGBB), rouge à la place.");
        return Color.RED;
    }
}
